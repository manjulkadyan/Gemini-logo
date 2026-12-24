# The engine loads its alpha maps as Java resources; keep the class used as the anchor.
-keep class com.manjulkadyan.unblend.core.AlphaTemplate { *; }

# RevenueCat, AdMob, UMP and Firebase ship their own consumer rules. Keep line numbers so
# Crashlytics stack traces stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# A compile-time annotation that the newer Play services tasks library refers to.
-dontwarn com.google.android.gms.common.annotation.NoNullnessRewrite

# LiteRT's native code looks these classes up by name, for example to throw LiteRtException when a
# phone's GPU can't run a model. Without them that error ends the app instead of falling back.
-keep class com.google.ai.edge.litert.** { *; }
