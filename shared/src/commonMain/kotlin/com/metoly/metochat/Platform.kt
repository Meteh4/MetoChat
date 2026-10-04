package com.metoly.metochat

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform