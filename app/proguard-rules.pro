# JNI: the native library binds these by name, so R8 must keep and not rename them.
-keep class com.commentarymic.app.audio.NativeEngine { native <methods>; }
