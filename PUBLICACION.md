# Publicar Horario Escolar (Android)

La app se reparte como APK desde una página web, pero cumple lo que Google Play pide hoy a una app nueva. Así se puede subir a la tienda después sin rehacer nada.

## Lo que ya está listo

| Requisito | Dónde quedó |
|---|---|
| Android 16 (API 36), obligatorio en Play desde el 31 de agosto de 2026 | `android/app/build.gradle.kts` |
| Versión firmada para publicar: APK (12 MB) y AAB | `android/app/build/outputs/apk/release/` y `bundle/release/` |
| Borrar cuenta desde la app (menú de la cuenta) y desde la web | App + `web/eliminar-cuenta.html` + `supabase/07_borrar_cuenta.sql` |
| Aviso de privacidad, enlazado en la app (login y menú de la cuenta) | `web/privacidad.html` |
| Sin permisos de alarma exacta (Play solo los acepta en apps de alarma o calendario) | Los recordatorios ahora pueden llegar unos minutos después |
| La sesión no se copia a respaldos de Google ni a otro teléfono | `android:allowBackup="false"` |
| Ícono adaptable (toma la forma de cada teléfono y los colores del tema en Android 13+) | `res/mipmap-anydpi-v26/` |
| Página de descarga con el APK, aviso de privacidad, borrar cuenta y el panel | Carpeta `web/` |
| Ícono 512×512 y gráfico 1024×500 para la ficha de la tienda | Carpeta `publicacion/` |

## Lo que falta antes de compartir el enlace

1. **Supabase → SQL Editor:** correr `supabase/07_borrar_cuenta.sql`. Sin esto, "Eliminar mi cuenta" da error.
2. **Correo de contacto:** en `web/privacidad.html` hay dos `[CORREO DE CONTACTO]` marcados en amarillo. Cámbialos por el correo real o pásamelo y lo pongo.
3. **Publicar la página:**
   1. Entra a [app.netlify.com/drop](https://app.netlify.com/drop) (cuenta gratis) y arrastra la carpeta `web` completa.
   2. En **Site configuration → Change site name** ponle `horario-escolar-tlajomulco`. Queda en `https://horario-escolar-tlajomulco.netlify.app`.
   3. Si ese nombre ya está ocupado, dime cuál quedó: la app tiene esa dirección guardada para abrir el aviso de privacidad y hay que recompilarla.
4. **Supabase → Authentication → URL Configuration:**
   - **Site URL:** `https://horario-escolar-tlajomulco.netlify.app/admin/`
   - **Redirect URLs:** la misma dirección.
   Con esto funcionan los correos de "confirmar cuenta" y "olvidé mi contraseña".
5. **Confirmación de correo (recomendado para producción):** sin ella, alguien podría crear una cuenta con un correo del Tec que no es suyo.
   - El correo que trae Supabase de fábrica solo manda unos pocos correos por hora, no alcanza para todo un grupo. Primero configura un servicio de correo en **Authentication → Emails → SMTP Settings**; por ejemplo Resend (plan gratis) o una cuenta de Gmail con contraseña de aplicación.
   - Después enciende **Confirm email** en **Sign In / Providers → Email**.
6. **Respaldar la llave de firma:** copia `android/horario-escolar.jks` y `android/keystore.properties` a una USB o a tu Drive personal. **Sin esos dos archivos no se puede actualizar la app nunca más** (los teléfonos rechazan una versión firmada con otra llave). No los compartas ni los subas a ningún lado público.
7. **Quitar los datos de prueba** cuando ya no los necesites: correr `supabase/08_limpiar_pruebas.sql`. Borra el grupo `PRUEBA1` y las aulas de ejemplo; el horario real (7AS) no se toca.

## Sacar una versión nueva

1. En `android/app/build.gradle.kts`, subir `versionCode` en 1 y cambiar `versionName` (por ejemplo, `1.0.1`).
2. Compilar:
   ```bash
   cd android && JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot" /c/Android/gradle-8.11.1/bin/gradle assembleRelease bundleRelease
   ```
3. Copiar `android/app/build/outputs/apk/release/app-release.apk` a `web/HorarioEscolar.apk`, cambiar la versión en `web/index.html` y volver a arrastrar la carpeta `web` a Netlify (**Deploys → arrastrar**).
4. Quien ya tiene la app instala el APK nuevo encima: conserva su sesión y sus datos.

## Si después se sube a Google Play

**Cuenta:** Play Console, 25 USD una sola vez. Una cuenta personal nueva necesita una prueba cerrada con al menos 12 personas durante 14 días antes de publicar.

**Qué subir:** `android/app/build/outputs/bundle/release/app-release.aab` (no el APK). Al activar **Play App Signing**, la llave `horario-escolar.jks` funciona como llave de carga.

**Ficha de la tienda:**
- Nombre: `Horario Escolar`
- Descripción corta (80 caracteres): `Tu horario, avisos de tus maestros y tareas. Para el TecNM campus Tlajomulco.`
- Descripción completa:
  > Horario Escolar reúne tu horario del día, los avisos de tus maestros y tus tareas.
  >
  > Para alumnos: ves la clase de ahora con su avance y la siguiente, cargas el horario de tu grupo con el código que te da la escuela y recibes una notificación cuando tu maestro cancela la clase, llega tarde, da receso o cambia de aula. También llevas tus tareas, con recordatorios antes de cada clase y la noche anterior.
  >
  > Para maestros: registras tu entrada a clase escaneando el QR del aula, mandas avisos a tus grupos y dejas tareas.
  >
  > Es para la comunidad del TecNM campus Tlajomulco: se entra con el correo institucional @tlajomulco.tecnm.mx.
- Gráficos: `publicacion/icono-512.png`, `publicacion/grafico-1024x500.png` y al menos 2 capturas de pantalla tomadas en un teléfono (horario, avisos, tareas).
- Aviso de privacidad: `https://horario-escolar-tlajomulco.netlify.app/privacidad.html`
- Borrar cuenta: `https://horario-escolar-tlajomulco.netlify.app/eliminar-cuenta.html`

**Acceso a la app (App access):** la app pide iniciar sesión, así que Google necesita una cuenta de prueba. Crea una de alumno inscrita en un grupo y otra de maestro, y escribe sus correos y contraseñas en ese formulario.

**Seguridad de los datos (Data safety):**

| Pregunta | Respuesta |
|---|---|
| ¿Recopila datos? | Sí |
| Información personal | Nombre, correo electrónico, ID de usuario (número de control) |
| ID de dispositivo u otros | Sí: token de notificaciones de Firebase |
| Ubicación, fotos, contactos, finanzas, mensajes | No |
| Para qué | Funcionamiento de la app y administración de la cuenta |
| ¿Se comparten con terceros? | No (Supabase y Firebase son proveedores que procesan por cuenta de la app) |
| ¿Cifrados en tránsito? | Sí |
| ¿El usuario puede pedir que se borren? | Sí, en la app y en la página de borrar cuenta |

**Otros formularios:** sin anuncios; público objetivo de 18 años o más (estudiantes universitarios, evita las reglas de apps para niños); clasificación de contenido: herramienta educativa, sin violencia, apuestas ni contenido para adultos.

## Pendiente para iOS (cuando haya Mac y cuenta de Apple)

La App Store pide lo mismo: borrar cuenta dentro de la app y aviso de privacidad. La función `borrar_mi_cuenta` y las páginas web ya sirven; falta agregar las opciones en la app de iOS.
