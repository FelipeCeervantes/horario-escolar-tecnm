-- Asistencia de alumnos (versión inicial, sencilla).
-- El alumno escanea el MISMO QR fijo del aula que usa el maestro. Cuenta solo si:
--   · el alumno está inscrito en la clase que toca en esa aula a esa hora (con los cambios de horario del día),
--   · el maestro YA registró su llegada a esa clase hoy (eso "abre" la lista, sin botón extra),
--   · la clase no se canceló ("No habrá clase").
-- Todavía no hay controles contra trampas: el maestro revisa la lista y corrige a mano.
-- Solo se guarda la hora; asistencia / retardo / falta se definen después con la escuela.
-- Correr una vez en Supabase > SQL Editor (después de 09_cambios_clase.sql).

create table asistencia_alumnos (
  bloque_id uuid not null references bloques on delete cascade,
  fecha     date not null,
  alumno_id uuid not null references perfiles on delete cascade,
  marcado   timestamptz not null default now(),
  origen    text not null default 'qr' check (origen in ('qr', 'maestro')),   -- 'maestro' = la puso a mano
  primary key (bloque_id, fecha, alumno_id)
);

alter table asistencia_alumnos enable row level security;

-- Se lee directo; se escribe SOLO con las funciones de abajo (no hay permisos de insert/update/delete).
create policy admin on asistencia_alumnos for all using (es_admin()) with check (es_admin());
create policy propias on asistencia_alumnos for select to authenticated using (alumno_id = auth.uid());
create policy maestro_ve on asistencia_alumnos for select to authenticated
  using (exists (select 1 from bloques b where b.id = bloque_id and es_maestro_de(b.clase_id)));

create function clase_cancelada(c uuid, f date) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from avisos where clase_id = c and fecha = f and tipo = 'sin_clase')
$$;

-- El alumno escanea el QR del aula.
create function marcar_asistencia_alumno(p_token text) returns asistencia_alumnos
language plpgsql security definer set search_path = public as $$
declare
  ahora timestamp := hora_mx();
  hoy date := ahora::date;
  v_bloque uuid;
  v_clase uuid;
  r asistencia_alumnos;
begin
  with hoy_toca as (
    select bl.id, bl.clase_id, bl.inicio, bl.fin, bl.aula_id from bloques bl
    where bl.dia = extract(isodow from hoy)
      and not exists (select 1 from cambios_clase k where k.bloque_id = bl.id and k.fecha = hoy)
    union all
    select k.bloque_id, bl.clase_id, k.inicio, k.fin, coalesce(k.aula_id, bl.aula_id)
    from cambios_clase k join bloques bl on bl.id = k.bloque_id
    where k.nueva_fecha = hoy
  )
  select t.id, t.clase_id into v_bloque, v_clase
  from hoy_toca t
  join aula_qr q on q.aula_id = t.aula_id
  where q.token = p_token
    and exists (select 1 from inscripciones i where i.clase_id = t.clase_id and i.alumno_id = auth.uid())
    and ahora::time between t.inicio - interval '15 minutes' and t.fin
  order by t.inicio
  limit 1;

  if v_bloque is null then
    raise exception 'No tienes clase en esta aula a esta hora';
  end if;
  if clase_cancelada(v_clase, hoy) then
    raise exception 'Esta clase se canceló hoy';
  end if;
  if not exists (select 1 from asistencias where bloque_id = v_bloque and fecha = hoy) then
    raise exception 'Tu maestro todavía no registra su llegada. Vuelve a escanear cuando llegue.';
  end if;

  insert into asistencia_alumnos (bloque_id, fecha, alumno_id)
  values (v_bloque, hoy, auth.uid())
  on conflict (bloque_id, fecha, alumno_id) do nothing
  returning * into r;

  if r.bloque_id is null then
    raise exception 'Ya registraste tu asistencia en esta clase';
  end if;
  return r;
end $$;

-- La lista de una clase para su maestro: todos los alumnos inscritos y, si marcaron, a qué hora.
create function lista_de_clase(p_bloque uuid, p_fecha date default null)
returns table (alumno_id uuid, nombre text, num_control text, marcado timestamptz, origen text)
language sql stable security definer set search_path = public as $$
  select p.id, p.nombre, p.num_control, a.marcado, a.origen
  from bloques b
  join inscripciones i on i.clase_id = b.clase_id
  join perfiles p on p.id = i.alumno_id and p.rol = 'alumno'
  left join asistencia_alumnos a
    on a.bloque_id = b.id and a.alumno_id = p.id and a.fecha = coalesce(p_fecha, hora_mx()::date)
  where b.id = p_bloque and es_maestro_de(b.clase_id)
  order by p.nombre
$$;

-- El maestro pone o quita a un alumno a mano (justificantes, el que no trae celular, el que marcó sin estar).
create function corregir_asistencia(p_bloque uuid, p_alumno uuid, p_presente boolean, p_fecha date default null)
returns void
language plpgsql security definer set search_path = public as $$
declare
  hoy date := hora_mx()::date;
  f date := coalesce(p_fecha, hoy);
  c uuid;
begin
  select clase_id into c from bloques where id = p_bloque;
  if c is null or not es_maestro_de(c) then
    raise exception 'Esta clase no es tuya';
  end if;
  if f > hoy or f < hoy - 7 then
    raise exception 'Solo puedes corregir la asistencia de la última semana';
  end if;
  if clase_cancelada(c, f) then
    raise exception 'Esa clase se canceló: no lleva asistencia';
  end if;
  if not exists (select 1 from inscripciones where clase_id = c and alumno_id = p_alumno) then
    raise exception 'Ese alumno no está inscrito en esta clase';
  end if;

  if p_presente then
    insert into asistencia_alumnos (bloque_id, fecha, alumno_id, origen)
    values (p_bloque, f, p_alumno, 'maestro')
    on conflict (bloque_id, fecha, alumno_id) do nothing;
  else
    delete from asistencia_alumnos where bloque_id = p_bloque and fecha = f and alumno_id = p_alumno;
  end if;
end $$;

-- "No habrá clase" anula la asistencia de ese día: así no cuenta como falta para nadie.
create function anular_asistencia_cancelada() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  if new.tipo = 'sin_clase' then
    delete from asistencia_alumnos a using bloques b
    where b.id = a.bloque_id and b.clase_id = new.clase_id and a.fecha = new.fecha;
  end if;
  return new;
end $$;

create trigger al_cancelar_clase after insert on avisos
for each row execute function anular_asistencia_cancelada();
