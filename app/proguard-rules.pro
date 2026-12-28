# Default Android + library consumer rules cover the rest of the app.
# The model runtime is called from native code, so its Java side must keep its names.
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
