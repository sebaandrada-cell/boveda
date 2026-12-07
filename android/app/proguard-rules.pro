# Reglas de R8 para la release de Bóveda.

# Mantener números de línea en los informes de errores (el nombre del archivo se oculta).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Credential Manager: carga el proveedor de Play Services por reflexión.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }

# Google ID (inicio de sesión con Google).
-keep class com.google.android.libraries.identity.googleid.** { *; }

# BouncyCastle: solo usamos las clases de curva (X25519) directamente, sin proveedor JCA.
# Se mantienen por si alguna se carga por nombre y se silencian los avisos de lo que no usamos.
-keep class org.bouncycastle.math.ec.rfc7748.** { *; }
-dontwarn org.bouncycastle.**

# Tink (dentro de androidx.security:security-crypto) referencia anotaciones que no van en la app.
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
