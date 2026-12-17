-- Horario Escolar: esquema de Supabase (Postgres).
-- Se pega completo en Supabase > SQL Editor > Run.
-- Días: 1 = lunes ... 7 = domingo (ISO). En Swift: Calendar.weekday = dia % 7 + 1.

create type rol as enum ('alumno', 'maestro', 'admin');
create type tipo_aviso as enum ('sin_clase', 'tarde', 'receso', 'cambio_aula', 'mensaje');

-- Usuarios ------------------------------------------------------------------

create table perfiles (
  id          uuid primary key references auth.users on delete cascade,
  nombre      text not null,
  rol         rol not null default 'alumno',
  num_control text unique,   -- para enlazar después con el sistema de la escuela
  creado      timestamptz not null default now()
);

-- Catálogo de la escuela (lo llena el admin) ---------------------------------

create table aulas (
  id     uuid primary key default gen_random_uuid(),
  nombre text not null unique                 -- "Edificio A - 12"
);

-- Lo que va impreso en el QR de cada aula. Tabla aparte para que nadie más que el admin lo lea.
create table aula_qr (
  aula_id uuid primary key references aulas on delete cascade,
  token   text not null unique default replace(gen_random_uuid()::text, '-', '')
);

create table materias (
  id     uuid primary key default gen_random_uuid(),
  clave  text unique,
  nombre text not null
);

create table grupos (
  id      uuid primary key default gen_random_uuid(),
  nombre  text not null,                      -- "5A ISC"
  periodo text not null,                      -- "AGO-DIC 2026"
  codigo  text not null unique                -- el alumno lo escribe para cargar su horario
);

-- Una clase = una materia que un maestro da a un grupo.
create table clases (
  id         uuid primary key default gen_random_uuid(),
  materia_id uuid not null references materias,
  grupo_id   uuid not null references grupos on delete cascade,
  maestro_id uuid references perfiles on delete set null,
  color      int not null default 0
);

-- Cada clase tiene varios bloques a la semana (el Slot de la app actual).
create table bloques (
  id       uuid primary key default gen_random_uuid(),
  clase_id uuid not null references clases on delete cascade,
  dia      smallint not null check (dia between 1 and 7),
  inicio   time not null,
  fin      time not null check (fin > inicio),
  aula_id  uuid references aulas on delete set null
);

-- Qué clases toma cada alumno (con el código se inscribe a todas las del grupo y luego quita/agrega).
create table inscripciones (
  alumno_id uuid references perfiles on delete cascade,
  clase_id  uuid references clases on delete cascade,
  primary key (alumno_id, clase_id)
);

-- Lo que generan los maestros -------------------------------------------------

-- Solo se guarda cuándo escaneó. A tiempo / retardo / falta: SE DEFINE DESPUÉS con el profesor.
create table asistencias (
  id         uuid primary key default gen_random_uuid(),
  bloque_id  uuid not null references bloques on delete cascade,
  maestro_id uuid references perfiles on delete set null,   -- vacío si el maestro borró su cuenta
  fecha      date not null,
  escaneado  timestamptz not null default now(),
  unique (bloque_id, fecha)
);

create table avisos (
  id         uuid primary key default gen_random_uuid(),
  clase_id   uuid not null references clases on delete cascade,
  maestro_id uuid references perfiles on delete set null,   -- vacío si el maestro borró su cuenta
  tipo       tipo_aviso not null,
  fecha      date not null,                   -- día en que aplica
  minutos    int,                             -- para 'tarde' y 'receso'
  aula_id    uuid references aulas on delete set null,           -- para 'cambio_aula'
  texto      text,
  creado     timestamptz not null default now()
);

create table tareas_clase (
  id          uuid primary key default gen_random_uuid(),
  clase_id    uuid not null references clases on delete cascade,
  titulo      text not null,
  descripcion text,
  entrega     timestamptz not null,
  creado      timestamptz not null default now()
);

-- Avisos push: el token de Firebase de cada teléfono (lo usa la función "avisar").
create table push_tokens (
  token       text primary key,
  usuario_id  uuid not null references perfiles on delete cascade,
  plataforma  text not null default 'android',
  actualizado timestamptz not null default now()
);

-- Ayudantes para los permisos -------------------------------------------------

create function es_admin() returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from perfiles where id = auth.uid() and rol = 'admin')
$$;

create function es_maestro_de(c uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from clases where id = c and maestro_id = auth.uid())
$$;

create function inscrito_en(c uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from inscripciones where clase_id = c and alumno_id = auth.uid())
$$;

-- Registro: solo correo institucional; todos entran como alumno y el admin sube a maestro.
create function nuevo_usuario() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  if new.email not ilike '%@tlajomulco.tecnm.mx' then
    raise exception 'Usa tu correo institucional';
  end if;
  insert into perfiles (id, nombre, num_control)
  values (new.id,
          coalesce(new.raw_user_meta_data->>'nombre', new.email),
          new.raw_user_meta_data->>'num_control');
  return new;
end $$;

create trigger al_registrarse after insert on auth.users
for each row execute function nuevo_usuario();

-- Borrar mi cuenta (lo exige Google Play): se van el perfil, inscripciones y teléfonos;
-- los registros de la escuela se quedan sin el nombre (on delete set null).
create function borrar_mi_cuenta() returns void
language plpgsql security definer set search_path = public as $$
begin
  if auth.uid() is null then
    raise exception 'Inicia sesión para borrar tu cuenta';
  end if;
  delete from auth.users where id = auth.uid();
end $$;

-- Asistencia por QR: el maestro manda el token del QR y el servidor valida aula + hora con su propio reloj.
-- PENDIENTE: confirmar la ventana (15 min antes hasta el fin de la clase es provisional).
create function marcar_asistencia(p_token text) returns asistencias
language plpgsql security definer set search_path = public as $$
declare
  ahora timestamp := now() at time zone 'America/Mexico_City';
  b bloques;
  r asistencias;
begin
  select bl.* into b
  from bloques bl
  join clases c on c.id = bl.clase_id
  join aula_qr q on q.aula_id = bl.aula_id
  where q.token = p_token
    and c.maestro_id = auth.uid()
    and bl.dia = extract(isodow from ahora)
    and ahora::time between bl.inicio - interval '15 minutes' and bl.fin
  order by bl.inicio
  limit 1;

  if not found then
    raise exception 'No tienes clase en esta aula a esta hora';
  end if;

  insert into asistencias (bloque_id, maestro_id, fecha)
  values (b.id, auth.uid(), ahora::date)
  on conflict (bloque_id, fecha) do nothing
  returning * into r;

  if r.id is null then
    raise exception 'Ya registraste esta clase hoy';
  end if;
  return r;
end $$;

-- Permisos (Row Level Security) ----------------------------------------------

alter table perfiles      enable row level security;
alter table aulas         enable row level security;
alter table aula_qr       enable row level security;
alter table materias      enable row level security;
alter table grupos        enable row level security;
alter table clases        enable row level security;
alter table bloques       enable row level security;
alter table inscripciones enable row level security;
alter table asistencias   enable row level security;
alter table avisos        enable row level security;
alter table tareas_clase  enable row level security;
alter table push_tokens   enable row level security;

-- El admin puede todo en todas las tablas.
create policy admin on perfiles      for all using (es_admin()) with check (es_admin());
create policy admin on aulas         for all using (es_admin()) with check (es_admin());
create policy admin on aula_qr       for all using (es_admin()) with check (es_admin());
create policy admin on materias      for all using (es_admin()) with check (es_admin());
create policy admin on grupos        for all using (es_admin()) with check (es_admin());
create policy admin on clases        for all using (es_admin()) with check (es_admin());
create policy admin on bloques       for all using (es_admin()) with check (es_admin());
create policy admin on inscripciones for all using (es_admin()) with check (es_admin());
create policy admin on asistencias   for all using (es_admin()) with check (es_admin());
create policy admin on avisos        for all using (es_admin()) with check (es_admin());
create policy admin on tareas_clase  for all using (es_admin()) with check (es_admin());

-- Horarios y nombres son información pública de la escuela para cualquiera con sesión.
-- Nadie edita su propio perfil (así nadie se cambia el rol); lo hace el admin.
create policy leer on perfiles for select to authenticated using (true);
create policy leer on aulas    for select to authenticated using (true);
create policy leer on materias for select to authenticated using (true);
create policy leer on grupos   for select to authenticated using (true);
create policy leer on clases   for select to authenticated using (true);
create policy leer on bloques  for select to authenticated using (true);

-- El alumno maneja sus inscripciones; el maestro ve quién está en sus clases.
create policy propias on inscripciones for all to authenticated
  using (alumno_id = auth.uid()) with check (alumno_id = auth.uid());
create policy maestro_ve on inscripciones for select to authenticated
  using (es_maestro_de(clase_id));

-- Asistencias: el maestro ve las suyas; solo se crean con marcar_asistencia().
create policy propias on asistencias for select to authenticated using (maestro_id = auth.uid());
-- Los alumnos ven cuándo llegó el maestro a sus clases (aviso "el maestro ya llegó").
create policy alumnos_ven on asistencias for select to authenticated
  using (exists (select 1 from bloques b where b.id = bloque_id and inscrito_en(b.clase_id)));

-- Avisos y tareas: los ve quien está inscrito; los crea/edita el maestro de la clase.
create policy leer on avisos for select to authenticated
  using (inscrito_en(clase_id) or es_maestro_de(clase_id));
create policy maestro on avisos for all to authenticated
  using (es_maestro_de(clase_id))
  with check (es_maestro_de(clase_id) and maestro_id = auth.uid());

create policy leer on tareas_clase for select to authenticated
  using (inscrito_en(clase_id) or es_maestro_de(clase_id));
create policy maestro on tareas_clase for all to authenticated
  using (es_maestro_de(clase_id)) with check (es_maestro_de(clase_id));

-- El teléfono queda a nombre de quien tiene la sesión abierta, aunque antes fuera de otra cuenta.
create function registrar_push(p_token text, p_plataforma text default 'android') returns void
language sql security definer set search_path = public as $$
  insert into push_tokens (token, usuario_id, plataforma, actualizado)
  values (p_token, auth.uid(), p_plataforma, now())
  on conflict (token) do update set usuario_id = auth.uid(), plataforma = excluded.plataforma, actualizado = now();
$$;

-- Cada quien solo maneja los tokens de sus propios teléfonos.
create policy propios on push_tokens for all to authenticated
  using (usuario_id = auth.uid()) with check (usuario_id = auth.uid());

-- Avisos y tareas llegan en vivo a las apps abiertas.
alter publication supabase_realtime add table avisos, tareas_clase;
