# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# LSPosed HiddenApiBypass
-keep class org.lsposed.hiddenapibypass.** { *; }

# Keep source file names and line numbers for readable local crash logs in release builds
-keepattributes SourceFile,LineNumberTable
