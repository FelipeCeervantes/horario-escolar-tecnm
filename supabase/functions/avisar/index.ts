// Función "avisar" (Supabase > Edge Functions). La llama un Database Webhook cada vez que un maestro
// guarda un aviso, deja una tarea o registra su entrada con el QR, y manda push con Firebase Cloud Messaging
// a los alumnos inscritos.
// Secreto necesario: FCM_SERVICE_ACCOUNT = el JSON completo de la cuenta de servicio de Firebase.
// SUPABASE_URL y SUPABASE_SERVICE_ROLE_KEY ya los pone Supabase.

type Fila = Record<string, any>;
type CuentaServicio = { project_id: string; client_email: string; private_key: string };

const DIAS = ["domingo", "lunes", "martes", "miércoles", "jueves", "viernes", "sábado"];

/** Lo que dice el aviso, igual que en las apps. */
export function textoAviso(tipo: string, minutos: number | null, aula: string | null, texto: string | null): string {
  const principal = {
    sin_clase: "No habrá clase",
    tarde: `El maestro llega ${minutos ?? 0} min tarde`,
    receso: `Receso de ${minutos ?? 0} min`,
    cambio_aula: "Cambio de aula" + (aula ? ` → ${aula}` : ""),
  }[tipo] ?? (texto ?? "");
  return tipo === "mensaje" || !texto ? principal : `${principal} · ${texto}`;
}

/** "" si el aviso es para hoy; si no, cuándo: "mañana" o "el viernes 24". */
export function cuando(fecha: string, hoy: string): string {
  if (fecha === hoy) return "";
  const d = new Date(fecha + "T12:00:00Z");
  const manana = new Date(hoy + "T12:00:00Z");
  manana.setUTCDate(manana.getUTCDate() + 1);
  if (d.getTime() === manana.getTime()) return "mañana";
  return `el ${DIAS[d.getUTCDay()]} ${d.getUTCDate()}`;
}

/** Título, texto y canal de Android para una fila nueva de avisos, tareas_clase o asistencias. */
export function mensaje(tabla: string, fila: Fila, materia: string, aula: string | null, hoy: string) {
  if (tabla === "asistencias") {
    // "7:03", en 24 horas como en la app.
    const [h, m] = new Date(fila.escaneado).toLocaleTimeString("en-GB", { timeZone: "America/Mexico_City", hour: "2-digit", minute: "2-digit" }).split(":");
    const hora = `${Number(h)}:${m}`;
    return { title: materia, body: `El maestro ya llegó · ${hora}`, canal: "avisos" };
  }
  if (tabla === "tareas_clase") {
    const entrega = new Date(fila.entrega).toLocaleDateString("es-MX", {
      timeZone: "America/Mexico_City", weekday: "long", day: "numeric", month: "short",
    });
    return { title: `Nueva tarea · ${materia}`, body: `${fila.titulo} · entrega el ${entrega}`, canal: "tareas" };
  }
  const dia = cuando(fila.fecha, hoy);
  return {
    title: dia ? `${materia} · ${dia}` : materia,
    body: textoAviso(fila.tipo, fila.minutos, aula, fila.texto),
    canal: "avisos",
  };
}

/** Aviso o votación del jefe de grupo. */
export function mensajeGrupo(fila: Fila, grupo: string) {
  return fila.opciones
    ? { title: `Votación · ${grupo}`, body: `${fila.texto} · Entra a la app para votar.`, canal: "avisos" }
    : { title: `Jefe de grupo · ${grupo}`, body: fila.texto, canal: "avisos" };
}

const b64url = (bytes: Uint8Array) =>
  btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");

/** JWT firmado con la llave de la cuenta de servicio → token de acceso de Google para FCM. */
export async function jwtFirmado(sa: CuentaServicio, ahora = Math.floor(Date.now() / 1000)): Promise<string> {
  const json = (o: object) => b64url(new TextEncoder().encode(JSON.stringify(o)));
  const sinFirma = json({ alg: "RS256", typ: "JWT" }) + "." + json({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: ahora,
    exp: ahora + 3600,
  });
  const der = Uint8Array.from(atob(sa.private_key.replace(/-----[^-]+-----|\s/g, "")), (c) => c.charCodeAt(0));
  const llave = await crypto.subtle.importKey("pkcs8", der, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
  const firma = new Uint8Array(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", llave, new TextEncoder().encode(sinFirma)));
  return sinFirma + "." + b64url(firma);
}

async function tokenGoogle(sa: CuentaServicio): Promise<string> {
  const r = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion: await jwtFirmado(sa) }),
  });
  const j = await r.json();
  if (!j.access_token) throw new Error("Google no dio token: " + JSON.stringify(j));
  return j.access_token;
}

export async function manejar(req: Request, env: (k: string) => string | undefined): Promise<Response> {
  const { table, record: pedido } = await req.json();
  if (!["avisos", "tareas_clase", "asistencias", "solicitudes_cambio", "avisos_grupo"].includes(table) || !pedido?.id) return new Response("ignorado", { status: 200 });

  const url = env("SUPABASE_URL")!, llave = env("SUPABASE_SERVICE_ROLE_KEY")!;
  const db = async (ruta: string, init: RequestInit = {}) => {
    const r = await fetch(`${url}/rest/v1/${ruta}`, { ...init, headers: { apikey: llave, Authorization: `Bearer ${llave}` } });
    return init.method === "DELETE" ? null : r.json();
  };

  // La llave pública (anon) viene dentro de las apps, así que cualquiera podría llamar a esta función.
  // Por eso no se usa lo que trae la petición: se lee la fila de la base y solo se avisa si es de hace menos de 2 min.
  const [record] = await db(`${table}?id=eq.${encodeURIComponent(pedido.id)}&select=*`);
  if (!record || Date.now() - Date.parse(record.creado ?? record.escaneado) > 120_000) return new Response("ignorado", { status: 200 });

  let destinos: string[];
  let m: { title: string; body: string; canal: string };
  if (table === "solicitudes_cambio") {
    // Una solicitud de intercambio solo le llega al maestro al que se la mandaron.
    const [de] = await db(`perfiles?id=eq.${record.de_maestro}&select=nombre`);
    destinos = [record.para_maestro];
    m = { title: "Solicitud de cambio de clase", body: `${de?.nombre ?? "Un maestro"} te propone intercambiar una clase. Revísala en Cambios de clase.`, canal: "avisos" };
  } else if (table === "avisos_grupo") {
    // Aviso o votación del jefe de grupo: a los alumnos inscritos en alguna clase del grupo, menos al jefe.
    const [g] = await db(`grupos?id=eq.${record.grupo_id}&select=nombre`);
    const ins: Fila[] = await db(`inscripciones?select=alumno_id,clase:clases!inner(grupo_id),alumno:perfiles(rol)&clase.grupo_id=eq.${record.grupo_id}`);
    destinos = [...new Set(ins.filter((a) => a.alumno?.rol === "alumno" && a.alumno_id !== record.autor_id).map((a) => a.alumno_id as string))];
    if (!destinos.length) return new Response("sin alumnos", { status: 200 });
    m = mensajeGrupo(record, g?.nombre ?? "tu grupo");
  } else {
    // La asistencia es de un bloque del horario; la clase sale del bloque.
    const claseId = table === "asistencias"
      ? (await db(`bloques?id=eq.${record.bloque_id}&select=clase_id`))[0]?.clase_id
      : record.clase_id;
    if (!claseId) return new Response("ignorado", { status: 200 });

    const [clase] = await db(`clases?id=eq.${claseId}&select=materia:materias(nombre)`);
    // Solo alumnos: nunca el maestro que mandó el aviso, aunque esté inscrito en su clase (pasa al hacer pruebas).
    const inscritos: Fila[] = await db(`inscripciones?clase_id=eq.${claseId}&select=alumno_id,alumno:perfiles(rol)`);
    destinos = inscritos.filter((a) => a.alumno?.rol === "alumno" && a.alumno_id !== record.maestro_id).map((a) => a.alumno_id);
    if (!destinos.length) return new Response("sin alumnos", { status: 200 });
    const aula = record.aula_id ? (await db(`aulas?id=eq.${record.aula_id}&select=nombre`))[0]?.nombre ?? null : null;
    const hoy = new Date().toLocaleDateString("en-CA", { timeZone: "America/Mexico_City" });
    m = mensaje(table, record, clase?.materia?.nombre ?? "Tu clase", aula, hoy);
  }
  const tokens: Fila[] = await db(`push_tokens?usuario_id=in.(${destinos.join(",")})&select=token`);
  if (!tokens.length) return new Response("sin teléfonos registrados", { status: 200 });
  const sa: CuentaServicio = JSON.parse(env("FCM_SERVICE_ACCOUNT")!);
  const acceso = await tokenGoogle(sa);

  let enviados = 0;
  await Promise.all(tokens.map(async ({ token }) => {
    const r = await fetch(`https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`, {
      method: "POST",
      headers: { Authorization: `Bearer ${acceso}`, "Content-Type": "application/json" },
      body: JSON.stringify({
        message: {
          token,
          notification: { title: m.title, body: m.body },
          data: { canal: m.canal },
          android: { priority: "HIGH", notification: { channel_id: m.canal } },
        },
      }),
    });
    if (r.ok) enviados++;
    // Teléfono que ya no existe (app borrada o token viejo): se quita de la lista.
    else if (r.status === 404 || (await r.text()).includes("UNREGISTERED")) {
      await db(`push_tokens?token=eq.${encodeURIComponent(token)}`, { method: "DELETE" });
    }
  }));
  return new Response(`enviados ${enviados} de ${tokens.length}`, { status: 200 });
}

// @ts-ignore: Deno solo existe en Supabase; las pruebas locales importan las funciones de arriba.
if (typeof Deno !== "undefined") Deno.serve((req: Request) => manejar(req, (k) => Deno.env.get(k)));
