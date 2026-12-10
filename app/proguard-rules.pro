# Project-specific R8 rules. Check any change with the releaseCheck build on the phone
# (./gradlew installReleaseCheck, see docs/DEVELOPING.md); debug builds don't run R8.

# ML Kit finds its components through <meta-data> entries in the merged manifest
# (ComponentDiscovery) and creates each registrar with its no-argument constructor, by
# reflection. R8 full mode (the AGP 9 default) keeps the class names but drops that constructor,
# so ML Kit failed to start and the home screen crashed on launch. Found with releaseCheck.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
