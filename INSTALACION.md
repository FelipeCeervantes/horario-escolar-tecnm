# Horario Escolar: cómo ponerlo en marcha

Qué hay en cada lado (el plan completo está en [PLAN.md](PLAN.md); para publicar, ver [PUBLICACION.md](PUBLICACION.md)):

| Parte | Dónde |
|---|---|
| Base de datos | [supabase/schema.sql](supabase/schema.sql) + [supabase/datos_prueba.sql](supabase/datos_prueba.sql) |
| App iOS | WSL `~/HorarioEscolar` (copia de `~/Horario`; el original no se tocó) |
| App Android | [android/](android/) |
| Panel admin | [web/admin/index.html](web/admin/index.html) (dentro de la página pública `web/`) |
| Poner las claves | [configurar.sh](configurar.sh) |

## 1. Supabase (una sola vez)

1. Entra a [supabase.com](https://supabase.com) → **New project**. Anota la contraseña de la base que te pide.
2. **SQL Editor** → pega todo `supabase/schema.sql` → **Run**. Después haz lo mismo con `supabase/datos_prueba.sql` si quieres datos para probar.
3. **Project Settings → API**: copia la **Project URL** y la **anon public key** y córrelas en Git Bash desde esta carpeta:

   ```bash
   bash configurar.sh https://TU-PROYECTO.supabase.co TU-ANON-KEY
   ```

4. **Authentication → URL Configuration → Site URL**: pon la dirección donde publiques el panel (`web/admin/`) (GitHub Pages, Netlify…). Los enlaces de "confirmar correo" y "olvidé mi contraseña" abren esa página.
   Para probar rápido sin publicarla: **Authentication → Sign In / Providers → Email** y apaga **Confirm email**.

## 2. Hacerte administrador

Regístrate en cualquiera de las apps con tu correo `@tlajomulco.tecnm.mx` y en el **SQL Editor** corre:

```sql
update perfiles set rol = 'admin' where id = (select id from auth.users where email = 'tucorreo@tlajomulco.tecnm.mx');
```

Después abre `web/admin/index.html` en el navegador y entra con esa cuenta.

## 3. Compilar las apps (después de `configurar.sh`)

**iOS** (iTunes o Apple Devices abierto, iPhone conectado y desbloqueado):

```bash
wsl -d Ubuntu -e bash -lic "export USBMUXD_SOCKET_ADDRESS=172.18.144.1:27015; cd ~/HorarioEscolar && xtool dev"
```

Se instala como **Horario Escolar** junto a tu app original. Con Apple ID gratuito caduca a los 7 días; se reinstala con el mismo comando.

**Android**:

```bash
cd android && JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot" /c/Android/gradle-8.11.1/bin/gradle assembleDebug
```

El APK queda en `android/app/build/outputs/apk/debug/app-debug.apk`. Pásalo al teléfono e instálalo (hay que permitir "orígenes desconocidos").

## 4. Probar el flujo completo

1. **Alumno**: crea cuenta en la app → **Cargar con código** → `PRUEBA1` → elige clases → aparecen en Horario.
2. **Maestro**: crea otra cuenta → en el panel, **Usuarios** → cámbiala a `maestro` → **Clases** → asígnala a las clases de prueba.
3. **QR**: en el panel, **Aulas** → **Imprimir QR** de "Edificio A - 12". Abre la app como maestro a la hora de una de sus clases (o hasta 15 min antes) → **Escanear QR**.
4. **Panel → Asistencias**: aparece el registro; se puede exportar a Excel.
5. **Avisos**: como maestro, megáfono → "Llego 10 min tarde" → el alumno lo ve arriba de su horario al abrir o deslizar hacia abajo.

## 5. Notificaciones push en Android (Firebase)

Cuando un maestro guarda un aviso o deja una tarea, la función `avisar` de Supabase manda la notificación a los alumnos inscritos, aunque tengan la app cerrada. Los recordatorios de clase (10 min antes, mochila a las 20:00, tareas) no necesitan nada de esto: los programa el teléfono.

**En Firebase** ([console.firebase.google.com](https://console.firebase.google.com)):

1. **Crear un proyecto** → nombre `Horario Escolar` → Google Analytics desactivado.
2. **Agregar app → Android** → nombre del paquete `mx.tecnm.tlajomulco.horario` → **Registrar app** → descargar `google-services.json` y guardarlo en `android/app/`. Los demás pasos del asistente se pueden omitir.
3. **Configuración del proyecto** (engrane) → **Cuentas de servicio** → **Generar nueva clave privada**. Se descarga un `.json`: es secreto, no se comparte ni se sube a ningún lado.

**En Supabase:**

1. **SQL Editor** → correr `supabase/05_push.sql`.
2. **Edge Functions** → **Deploy a new function** → **Via Editor** → nombre `avisar` → pegar todo `supabase/functions/avisar/index.ts` → **Deploy**.
3. **Edge Functions** → **Secrets** → **Add new secret**: nombre `FCM_SERVICE_ACCOUNT`, valor = el contenido completo del `.json` del paso 3 de Firebase.
4. **Database** → **Webhooks** → **Create a new hook**: nombre `push_avisos`, tabla `avisos`, evento **Insert**, tipo **Supabase Edge Functions**, función `avisar`, método POST, con el encabezado de autorización (*Add auth header with service key*). Crear otro igual llamado `push_tareas` con la tabla `tareas_clase`.

**Después:** compilar de nuevo el APK (ya con `google-services.json`) e instalarlo. Al abrir la app y entrar, el teléfono se registra solo para recibir avisos.
