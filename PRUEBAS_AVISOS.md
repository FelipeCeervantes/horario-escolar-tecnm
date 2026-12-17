# Pruebas de avisos y notificaciones

Para revisar que todo llegue antes de repartir la app. Hace falta: un teléfono con cuenta de **maestro**, uno con cuenta de **alumno** inscrito en una clase de ese maestro, y de preferencia un Android y un iPhone de alumno.

Cómo leer el resultado:
- **Push (Android):** debe llegar aunque la app esté cerrada, en segundos.
- **iPhone:** no tiene push con la cuenta gratuita de Apple. Lo nuevo aparece al abrir la app, o cuando iOS la despierta en segundo plano (puede tardar de minutos a horas).
- **Si algo no llega:** en Supabase › SQL Editor corre `select status_code, content::text, created from net._http_response order by created desc limit 10;` justo después de la prueba. La respuesta de la función dice qué pasó: `enviados 1 de 1`, `sin alumnos`, `sin teléfonos registrados` o un error.

| # | Prueba | Quién la hace | Qué debe pasar | Android | iPhone |
|---|---|---|---|---|---|
| 1 | Aviso "No habrá clase" | Maestro, desde Avisar | El alumno recibe "Materia · No habrá clase"; su tarjeta grande cambia a Clase cancelada. El maestro **no** recibe nada. | ☐ | ☐ |
| 2 | Aviso "Llego tarde 10 min" | Maestro | El alumno recibe "El maestro llega 10 min tarde". | ☐ | ☐ |
| 3 | Aviso "Cambio de aula" | Maestro | El alumno recibe "Cambio de aula → Aula X". | ☐ | ☐ |
| 4 | Tarea del maestro | Maestro, en Grupos › Dejar tarea | El alumno recibe "Nueva tarea · Materia" y la ve en Tareas con la etiqueta del maestro. | ☐ | ☐ |
| 5 | El maestro ya llegó | Maestro escanea el QR del aula en su horario (desde 15 min antes) | El alumno recibe "Materia · El maestro ya llegó · 7:03". | ☐ | ☐ |
| 6 | Adelantar clase | Maestro A cancela su clase; maestro B, en Avisar › Cambios de clase, adelanta una de sus clases a ese horario | Los alumnos de B reciben "Clase adelantada: será el …"; en su horario la clase sale en el nuevo horario con "Cambio de horario solo este día". | ☐ | ☐ |
| 7 | Solicitud de intercambio | Maestro A propone un intercambio a B | B recibe "Solicitud de cambio de clase". Al aceptar, los alumnos de las dos clases reciben "Cambio de horario: …". | ☐ | ☐ |
| 8 | Registrar entrada en clase cambiada | Maestro escanea en el horario nuevo de una clase cambiada | Se registra la entrada (no dice "No tienes clase en esta aula a esta hora"). | ☐ | ☐ |
| 9 | Tarea nueva en TecTlajo | Un maestro sube una tarea en TecTlajo a una materia de "Mis materias" | Llega "Nueva tarea · Materia" (no es push: Android revisa cada hora aprox.; iPhone al abrir la app o en segundo plano). | ☐ | ☐ |
| 10 | Recordatorio de entrega de TecTlajo | Tarea con entrega al día siguiente | Llega "Pendiente · Materia" un día antes (o una hora antes si ya falta menos). | ☐ | ☐ |
| 11 | Recordatorio de clase | — | Llega 10 minutos antes de cada clase. | ☐ | ☐ |
| 12 | Prepara tu mochila | — | Llega a las 20:00 la noche anterior a un día con clases. | ☐ | ☐ |
| 13 | Mismo teléfono, otra cuenta | Cerrar sesión de alumno y entrar como maestro en el mismo teléfono; mandar un aviso desde otra cuenta de maestro a la clase del alumno | Ya no le llega al teléfono (ahora es de un maestro). | ☐ | — |
