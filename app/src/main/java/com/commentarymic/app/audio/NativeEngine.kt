package com.commentarymic.app.audio

object NativeEngine {
    init {
        System.loadLibrary("commentarymic")
    }

    external fun nativeOboeVersion(): String
}
