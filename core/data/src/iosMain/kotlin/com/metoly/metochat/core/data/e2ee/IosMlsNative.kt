@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.UnsafeNumber::class)

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.e2ee.ffi.MetochatMlsBuffer
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v1_abi_version
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v1_close
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v1_create
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v1_free_buffer
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v1_generate_packages
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v1_mark_published_batch
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v1_observe_directory
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v1_open
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v1_signature_key
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v1_unpublished_packages
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v2_abi_version
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v2_execute
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v2_free_private_buffer
import com.metoly.metochat.core.data.e2ee.ffi.metochat_mls_v2_operation_set_version
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.memcpy

/** Direct C ABI transport. Only IosMlsSessionBridge may hold/use a live handle under its mutex. */
internal class IosMlsNative {
    init {
        check(metochat_mls_v1_abi_version().toInt() == 1 &&
            metochat_mls_v2_abi_version().toInt() == 2 &&
            metochat_mls_v2_operation_set_version().toInt() == 1) {
            "Incompatible iOS MLS native operation set"
        }
    }

    fun create(path: String, owner: ByteArray, device: String, key: ByteArray): COpaquePointer =
        openStore(path, owner, device, key, create = true)

    fun open(path: String, owner: ByteArray, device: String, key: ByteArray): COpaquePointer =
        openStore(path, owner, device, key, create = false)

    private fun openStore(
        path: String, owner: ByteArray, device: String, key: ByteArray, create: Boolean,
    ): COpaquePointer = memScoped {
        val pathBytes = path.encodeToByteArray()
        val deviceBytes = device.encodeToByteArray()
        require(pathBytes.size in 1..4096 && owner.size == 16 &&
            validIosMlsDeviceId(device) && key.size == 32) { "Invalid iOS MLS open parameters" }
        val out = alloc<kotlinx.cinterop.COpaquePointerVar>()
        out.value = null
        pathBytes.address { pathPtr -> owner.address { ownerPtr ->
            deviceBytes.address { devicePtr -> key.address { keyPtr ->
                val status = if (create) metochat_mls_v1_create(
                    pathPtr, pathBytes.size.convert(), ownerPtr, owner.size.convert(),
                    devicePtr, deviceBytes.size.convert(), keyPtr, key.size.convert(), out.ptr.reinterpret(),
                ) else metochat_mls_v1_open(
                    pathPtr, pathBytes.size.convert(), ownerPtr, owner.size.convert(),
                    devicePtr, deviceBytes.size.convert(), keyPtr, key.size.convert(), out.ptr.reinterpret(),
                )
                if (status != 0 && out.value != null) {
                    // Contract says error returns null; close even if a buggy implementation didn't.
                    metochat_mls_v1_close(out.value!!.reinterpret())
                    out.value = null
                }
                checkStatus(status)
            } }
        } }
        out.value ?: error("MLS native returned no handle")
    }

    fun close(handle: COpaquePointer) { checkStatus(metochat_mls_v1_close(handle.reinterpret())) }

    fun signatureKey(handle: COpaquePointer): ByteArray = ByteArray(32).also { key ->
        key.address { checkStatus(metochat_mls_v1_signature_key(handle.reinterpret(), it, 32.convert())) }
    }

    fun observeDirectory(handle: COpaquePointer, user: ByteArray, revision: Long, roster: ByteArray): Int =
        memScoped {
            require(user.size == 16 && revision > 0 && roster.size in 2..(2 + 256 * 161))
            val observation = alloc<UIntVar>()
            observation.value = UInt.MAX_VALUE
            user.address { userPtr -> roster.address { rosterPtr ->
                checkStatus(metochat_mls_v1_observe_directory(handle.reinterpret(),
                    userPtr, user.size.convert(), revision, rosterPtr, roster.size.convert(),
                    observation.ptr))
            } }
            observation.value.toInt().also { check(it in 0..3) { "Invalid MLS directory observation" } }
        }

    fun generatePackages(handle: COpaquePointer, count: Int, expiry: Long, now: Long) {
        require(count in 1..25 && expiry > now)
        checkStatus(metochat_mls_v1_generate_packages(handle.reinterpret(), count.convert(), expiry, now))
    }

    fun unpublishedPackages(handle: COpaquePointer, now: Long): ByteArray = memScoped {
        val out = alloc<MetochatMlsBuffer>()
        out.data = null
        out.length = 0.convert()
        val status = metochat_mls_v1_unpublished_packages(handle.reinterpret(), now, out.ptr)
        copyAndFree(out, status, privateBuffer = false)
    }

    fun markPublishedBatch(handle: COpaquePointer, refs: ByteArray) {
        require(refs.size in 32..800 && refs.size % 32 == 0)
        refs.address { checkStatus(metochat_mls_v1_mark_published_batch(
            handle.reinterpret(), it, (refs.size / 32).convert())) }
    }

    fun execute(handle: COpaquePointer, request: ByteArray): ByteArray = memScoped {
        require(request.size in 1..(2 * 1024 * 1024)) { "Invalid MLS request length" }
        val out = alloc<MetochatMlsBuffer>()
        out.data = null
        out.length = 0.convert()
        val status = request.address { metochat_mls_v2_execute(
            handle.reinterpret(), it, request.size.convert(), out.ptr) }
        copyAndFree(out, status, privateBuffer = true)
    }

    /** Copy before releasing a library-owned allocation with the matching v1/v2 free function. */
    private fun copyAndFree(out: MetochatMlsBuffer, status: Int, privateBuffer: Boolean): ByteArray {
        try {
            checkStatus(status)
            val length = out.length.toLong()
            check(length in 0..(16 * 1024 * 1024).toLong() &&
                (length == 0L || out.data != null)) { "Invalid MLS native result length" }
            val result = ByteArray(length.toInt())
            if (length > 0) result.usePinned { memcpy(it.addressOf(0), out.data, out.length) }
            return result
        } finally {
            if (out.data != null) {
                val freed = if (privateBuffer) metochat_mls_v2_free_private_buffer(out.data, out.length)
                    else metochat_mls_v1_free_buffer(out.data, out.length)
                checkStatus(freed)
            }
        }
    }

    private fun checkStatus(status: Int) {
        // Codes only; never include the JSON body, owner, path, KeyPackage or key in logs.
        check(status == 0) { "iOS MLS native status $status" }
    }
}

private inline fun <T> ByteArray.address(block: (CPointer<UByteVar>) -> T): T {
    require(isNotEmpty()) { "Missing MLS input" }
    return usePinned { pinned -> block(pinned.addressOf(0).reinterpret()) }
}
