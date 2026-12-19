# Keep line numbers so crash stack traces stay readable.
-keepattributes SourceFile,LineNumberTable
# Retrofit reads generic return types (ApiResponse<T>) from method signatures.
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault
-renamesourcefileattribute SourceFile

# Moshi models use generated adapters (@JsonClass(generateAdapter = true));
# keep model class names so the generated *JsonAdapter lookups resolve.
-keep class com.maple.app.data.remote.** { *; }
# Backup file models (also @JsonClass): the backup format must survive minification.
-keep class com.maple.app.data.backup.** { *; }
-keep class com.maple.app.data.local.*Entity* { *; }
# Room stores these enum names as strings; renaming constants would break restored data.
-keepclassmembers enum com.maple.app.data.local.** { *; }

# Moshi @JsonClass DTOs: keep so generated adapters resolve after R8.
-keep class com.maple.app.data.local.** { *; }
-keep class com.maple.app.data.backup.** { *; }
