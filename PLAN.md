# Horario Escolar: plan del sistema

Sistema para que **los maestros registren su entrada a clase escaneando el QR del aula** y para que **los alumnos vean su horario**, reciban avisos de sus maestros y lleven sus tareas.

## Decisiones tomadas

| Tema | Decisión |
|---|---|
| iOS | Swift/SwiftUI, compilado con **xtool** desde Windows (WSL). Se parte de una **copia** de `~/Horario`; el original no se toca. |
| Android | **Kotlin + Jetpack Compose**, nativo. Se parece a SwiftUI y con Compose Multiplatform sirve después para escritorio. |
| Escritorio | Al final, reutilizando el código de Android (Compose Multiplatform). |
| Base de datos y login | **Supabase** (Postgres + login + permisos por rol + avisos en vivo). |
| Login | Correo institucional `@tlajomulco.tecnm.mx` + contraseña. El número de control se guarda en el perfil. Sesión guardada; se pide login otra vez cada 30 días. |
| Asistencia | **QR fijo impreso por aula.** El maestro lo escanea y el servidor valida aula, día y hora con su propio reloj. |
| Admin | **Panel web** (HTML + JS) para la computadora. |
| Zona horaria | `America/Mexico_City` (Guadalajara); el servidor usa esta hora para validar el QR. |
| Vista del maestro | Agenda (clase actual/siguiente) + semana + lista de grupos. |
| Materias del alumno | Las del grupo se cargan con un código (puede quitar/agregar clases) **y** puede agregar materias propias. |

## Arquitectura

```
  App iOS (SwiftUI, xtool)  ─┐
  App Android (Kotlin)      ─┼──►  Supabase  ◄── Panel admin (web)
  [después] Escritorio      ─┘     · Auth (login, sesión)
                                   · Postgres (supabase/schema.sql)
                                   · (Realtime queda listo para avisos en vivo)
```

Las apps hablan directo con la API REST de Supabase (unas 150 líneas en cada app, sin librerías extra, para no complicar la compilación con xtool). No hay servidor propio: las reglas de quién ve qué están en la base (Row Level Security) y la validación del QR es una función SQL (`marcar_asistencia`).

## Roles y pantallas

Una sola app; al iniciar sesión se muestra la vista según el rol.

**Alumno**: las 3 pestañas de la app actual
- **Horario**: igual que ahora (animaciones, % de avance de la clase). Muestra encima los avisos del día ("El profe llega 10 min tarde", "Hoy no hay clase de BD").
- **Materias**: las institucionales (solo lectura, con maestro y aula) + las propias. Botón "Cargar horario con código" → elige qué clases del grupo toma.
- **Tareas**: las suyas (como ahora) + las que pone el maestro (marcadas "del profe"; las puede tachar como hechas).
- Recordatorios locales igual que ahora: 10 min antes, "prepara tu mochila" y fechas de tareas.

**Maestro**
- **Hoy**: clase actual/siguiente con grupo, aula y avance. Botón grande **Escanear QR**. Botones rápidos de aviso: *No habrá clase* · *Llego 10/20/30 min tarde* · *Receso X min* · *Cambio de aula / mensaje*.
- **Semana**: su horario completo, con grupo y aula en cada bloque.
- **Grupos**: lista de sus grupos → avisos, tareas y alumnos inscritos de cada uno.

**Admin** (panel web)
- Maestros (subir de rol a un usuario registrado), aulas (+ imprimir su QR), materias, grupos (+ su código), clases y bloques.
- Reporte de asistencias por maestro/fecha y exportar a Excel (CSV).

## Base de datos

Completa y comentada en [supabase/schema.sql](supabase/schema.sql). Resumen:

| Tabla | Para qué |
|---|---|
| `perfiles` | Nombre, rol (alumno/maestro/admin), número de control. Se crea solo al registrarse. |
| `aulas` / `aula_qr` | Salones y el token secreto que va en su QR (solo el admin lo ve). |
| `materias`, `grupos` | Catálogo. El grupo tiene el **código** para cargar horario. |
| `clases` | Materia + grupo + maestro. |
| `bloques` | Día, hora inicio/fin y aula de cada clase (el `Slot` de la app actual). |
| `inscripciones` | Qué clases toma cada alumno (cubre alumnos irregulares). |
| `asistencias` | Bloque, fecha y **hora en que escaneó** el maestro. |
| `avisos` | Tipo, fecha en que aplica, minutos / aula nueva / texto. |
| `tareas_clase` | Tareas que el maestro deja a una clase. |

Las materias y tareas **propias** del alumno se quedan guardadas en el teléfono, como hoy (JSON).

## Flujos clave

1. **Registro / login**: correo institucional + contraseña (Supabase rechaza otros dominios). Todos entran como alumno; el admin cambia a maestro a quien corresponda.
2. **Cargar horario**: el alumno escribe el código del grupo → ve las clases de ese grupo → elige las que toma → se guardan en `inscripciones`. Puede repetirlo con otro código si lleva materias de otro grupo.
3. **Asistencia**: el maestro escanea el QR del aula → la app manda el token a `marcar_asistencia` → el servidor busca una clase de ese maestro, en esa aula, hoy, a esta hora → guarda la hora o responde "No tienes clase en esta aula a esta hora" / "Ya registraste esta clase hoy".
4. **Avisos**: el maestro elige el aviso y el/los grupos → se guarda en `avisos` → las apps lo bajan cada vez que se abren o se desliza hacia abajo.

## Fases

1. ✅ **Base**: `schema.sql` + `datos_prueba.sql` (probados en Postgres local). Falta crear el proyecto en Supabase (ver [README.md](README.md)).
2. ✅ **iOS alumno**: `~/HorarioEscolar` con login, horario por código, materias propias, tareas del profe. Compila con xtool.
3. ✅ **iOS maestro**: Hoy (con semana), Grupos, escaneo QR, avisos rápidos y tareas. Compila con xtool.
4. ✅ **Android**: misma app en Kotlin + Compose (`android/`). Compila el APK.
5. ✅ **Panel admin web** (`web/admin/index.html`): usuarios, aulas + QR para imprimir, materias, grupos, clases, asistencias + CSV.
6. **Después**: probar todo con el proyecto real de Supabase, reglas de asistencia, push en Android, recordatorios de clase en Android, escritorio, conexión con el sistema de la escuela.

## Pendiente de definir

- **Reglas de asistencia** (tolerancia, retardo, falta): *se define después con el profesor.* Por ahora solo se guarda la hora del escaneo. La ventana para poder escanear (15 min antes → fin de clase) es provisional.
- **Alta de maestros**: por ahora el admin los sube de rol; se puede cambiar a "clave de registro de maestro".
- **Carga automática desde el sistema de la escuela** (por número de control): a futuro.
- **Avisos push en iPhone**: con Apple ID gratuito iOS no recibe push; los avisos aparecen al abrir la app. En Android sí habrá push. Para push en iOS y para repartir la app a todos los iPhone hace falta cuenta Apple Developer ($99/año); xtool sigue sirviendo para compilar.
