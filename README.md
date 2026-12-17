<div align="center">

# 📅 Horario Escolar · TecNM campus Tlajomulco

**Sistema de horario, avisos y asistencia por QR para el Tecnológico de Tlajomulco:
app nativa de iPhone, app nativa de Android, panel web de administración y Supabase.**

![iOS](https://img.shields.io/badge/iOS-SwiftUI-0A84FF?logo=swift&logoColor=white)
![Android](https://img.shields.io/badge/Android-Kotlin%20%2B%20Jetpack%20Compose-3DDC84?logo=android&logoColor=white)
![Supabase](https://img.shields.io/badge/Supabase-Postgres%20%C2%B7%20Auth%20%C2%B7%20RLS-3ECF8E?logo=supabase&logoColor=white)
![Web](https://img.shields.io/badge/Panel-HTML%20%2B%20JS-F7DF1E?logo=javascript&logoColor=black)

<img src="publicacion/grafico-1024x500.png" alt="Horario Escolar" width="760">

</div>

> Copia pública del proyecto para portafolio. El repositorio de desarrollo es privado; aquí se quitaron
> las claves del servidor y los datos reales de grupos y maestros.

## Qué hace

**Alumnos**
- Cargan su horario con el código de su grupo y eligen las clases que llevan; también pueden agregar materias propias.
- Ven la clase actual con su porcentaje de avance, un widget en la pantalla de inicio y recordatorios antes de cada clase.
- Reciben los avisos de sus maestros ("No habrá clase", "Llego 10 min tarde", cambio de aula) y llevan sus tareas.
- Se conectan con el Moodle de la escuela usando la misma API que la app oficial; la contraseña nunca se guarda.

**Maestros**
- Registran su llegada **escaneando el QR fijo del aula**. El servidor valida aula, día y hora con su propio reloj.
- Mandan avisos rápidos y tareas a sus grupos, con notificación push en Android.
- Adelantan una clase a un horario que quedó libre o proponen un intercambio con otro maestro del grupo.

**Jefes de grupo:** mandan avisos y abren votaciones anónimas. No pueden cancelar clases.

**Administración (panel web):** usuarios y roles, aulas con QR para imprimir, materias, grupos, clases y reporte
de asistencias exportable a Excel.

## Arquitectura

```mermaid
flowchart LR
    IOS["App iPhone<br/>SwiftUI + widget"] --> SB
    AND["App Android<br/>Kotlin + Jetpack Compose"] --> SB
    WEB["Panel web<br/>HTML + JS"] --> SB
    subgraph SB["Supabase"]
        AUTH["Auth<br/>solo correos @tlajomulco.tecnm.mx"]
        PG[("Postgres<br/>Row Level Security por rol")]
        FN["Funciones SQL<br/>marcar_asistencia · cambios de clase"]
        EDGE["Edge Function avisar<br/>push con Firebase"]
    end
    EDGE --> FCM["Firebase Cloud Messaging"] --> AND
```

- **Sin servidor propio.** Los permisos están en la base (Row Level Security) y las reglas de negocio en funciones SQL.
- **Sin el SDK de Supabase:** cada app habla directo con su API REST (unas 150 líneas), para compilar fácil con xtool.
- **iOS compilado desde Windows** con [xtool](https://github.com/xtool-org/xtool) en WSL, sin Mac.

<img src="Diagrama_ER_Horario_Escolar.png" alt="Diagrama entidad-relación" width="760">

## Estructura

| Carpeta | Qué hay |
|---|---|
| `ios/` | App de iPhone en SwiftUI y widget |
| `android/` | App de Android en Kotlin + Jetpack Compose |
| `web/` | Página pública, panel de administración y baja de cuenta |
| `supabase/` | `schema.sql`, migraciones numeradas, datos de prueba y la Edge Function `avisar` |
| `PLAN.md` | Decisiones de diseño, roles, flujos y fases |

## Ponerlo en marcha

Guía completa en [INSTALACION.md](INSTALACION.md). En resumen:

1. Crear un proyecto de Supabase y correr `supabase/schema.sql` (y `datos_prueba.sql` para probar).
2. Poner la URL y la anon key en las apps y el panel: `bash configurar.sh https://TU-PROYECTO.supabase.co TU-ANON-KEY`.
3. Compilar Android con Gradle (`assembleDebug`) e iOS con `xtool dev`.

## Autor

**Felipe de Jesús Cervantes Vite**, estudiante de Ingeniería en Sistemas Computacionales en el TecNM campus Tlajomulco.
