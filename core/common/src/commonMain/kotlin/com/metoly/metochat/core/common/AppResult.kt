@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.common

import kotlinx.serialization.Serializable

/**
 * Typed result used across layer boundaries instead of throwing.
 *
 * Repositories return [AppResult]; ViewModels fold it into UI state.
 */
@Serializable
public sealed interface AppResult<out T, out E> {

    @Serializable
    public data class Success<out T>(val data: T) : AppResult<T, Nothing>

    @Serializable
    public data class Failure<out E>(val error: E) : AppResult<Nothing, E>
}

/** Result that carries no value on success. */
public typealias EmptyResult<E> = AppResult<Unit, E>

public inline fun <T, E, R> AppResult<T, E>.map(transform: (T) -> R): AppResult<R, E> =
    when (this) {
        is AppResult.Success -> AppResult.Success(transform(data))
        is AppResult.Failure -> this
    }

public inline fun <T, E> AppResult<T, E>.onSuccess(action: (T) -> Unit): AppResult<T, E> {
    if (this is AppResult.Success) action(data)
    return this
}

public inline fun <T, E> AppResult<T, E>.onFailure(action: (E) -> Unit): AppResult<T, E> {
    if (this is AppResult.Failure) action(error)
    return this
}

public fun <T, E> AppResult<T, E>.asEmpty(): EmptyResult<E> = map { }

public fun <T, E> AppResult<T, E>.getOrNull(): T? = (this as? AppResult.Success)?.data

public fun <T, E> AppResult<T, E>.errorOrNull(): E? = (this as? AppResult.Failure)?.error
