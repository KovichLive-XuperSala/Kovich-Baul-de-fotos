# Kovich Baul Familiar
Mueve fotos y videos a Kovich/Camera (con .nomedia), los renombra (20261217_00001_jpg.foto / 20261217_00001_mp4.video)
y los CIFRA (AES-256-GCM, llave protegida por el Keystore del cel). PIN de 4 dígitos, bloqueo tras 1 minuto
fuera de la app y capturas de pantalla bloqueadas.

1. Sube esta carpeta a un repositorio PRIVADO de GitHub (rama main). Incluye app/baul.jks (firma fija).
2. Actions > "Build APK" corre sola con cada push, o con "Run workflow".
3. Descarga el artefacto "Kovich-Baul-Familiar-apk" e instala app-debug.apk.
4. IMPORTANTE: en Baúl > "Respaldar llave" guarda el respaldo fuera del cel.
