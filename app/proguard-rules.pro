# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Conservar clase y firmas JNI de RustFxBridge cuando se active R8/ProGuard en release.
-keep class com.example.rust.RustFxBridge {
    *;
}
-keepclasseswithmembernames class * {
    native <methods>;
}
