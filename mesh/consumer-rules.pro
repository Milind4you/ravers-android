# Noise (southernstorm) looks up its primitives by name.
-keep class com.ravers.mesh.bitchat.noise.southernstorm.** { *; }
# BouncyCastle Ed25519 used for offline group message signatures.
-keep class org.bouncycastle.math.ec.rfc8032.** { *; }
-keep class org.bouncycastle.crypto.params.Ed25519** { *; }
-keep class org.bouncycastle.crypto.signers.Ed25519Signer { *; }
-dontwarn org.bouncycastle.**
