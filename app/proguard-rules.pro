# Keep ML Kit native bridges and models intact under R8 minification
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
-keep class org.json.** { *; }
-dontwarn org.json.**
-keep class com.atilika.kuromoji.** { *; }
-dontwarn com.atilika.kuromoji.**
