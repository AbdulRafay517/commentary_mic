package com.commentarymic.app.platform

import android.os.StatFs
import java.io.File

const val START_MIN_FREE_BYTES = 50L * 1024 * 1024
const val STOP_FREE_BYTES = 10L * 1024 * 1024

fun freeBytes(dir: File): Long = StatFs(dir.apply { mkdirs() }.path).availableBytes

fun canStartRecording(freeBytes: Long): Boolean = freeBytes >= START_MIN_FREE_BYTES
