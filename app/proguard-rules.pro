# Called from Rust, which the shrinker cannot see.
-keep, includedescriptorclasses class org.rustls.platformverifier.** { *; }
-keep class app.aleyo.Core { native <methods>; }
