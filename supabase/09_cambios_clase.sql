-- Cambios de horario de un solo día, solo entre maestros.
--  · Adelantar: si una clase del grupo quedó cancelada ("No habrá clase"), otro maestro del mismo grupo puede
--    pasar una de sus clases a ese horario con un botón. No pide aprobación: el horario ya quedó libre.
--  · Intercambio: un maestro le propone a otro maestro del mismo grupo intercambiar dos clases un día;
--    si el otro acepta, las dos se cambian solo ese día.
-- Los alumnos ven el cambio en su horario y les llega el aviso (es un aviso normal: usa push_avisos).
-- Correr una vez en Supabase > SQL Editor (en instalaciones nuevas, después de schema.sql).

-- Una clase (bloque) que un día se da en otro horario.
create table cambios_clase (
  id          uuid primary key default gen_random_uuid(),
  bloque_id   uuid not null references bloques on delete cascade,
  fecha       date not null,                 -- el día en que normalmente toca
  nueva_fecha date not null,                 -- el día en que se dará (puede ser el mismo)
  inicio      time not null,
  fin         time not null check (fin > inicio),
  aula_id     uuid references aulas on delete set null,
  motivo      text not null check (motivo in ('adelanto', 'intercambio')),
  maestro_id  uuid references perfiles on delete set null,
  creado      timestamptz not null default now(),
  unique (bloque_id, fecha)
);

create table solicitudes_cambio (
  id           uuid primary key default gen_random_uuid(),
  de_maestro   uuid not null references perfiles on delete cascade,
  para_maestro uuid not null references perfiles on delete cascade,
  bloque_de    uuid not null references bloques on delete cascade,
  fecha_de     date not null,
  bloque_para  uuid not null references bloques on delete cascade,
  fecha_para   date not null,
  mensaje      text,
  estado       text not null default 'pendiente' check (estado in ('pendiente', 'aceptada', 'rechazada')),
  creado       timestamptz not null default now()
);

alter table cambios_clase enable row level security;
alter table solicitudes_cambio enable row level security;

create policy admin on cambios_clase for all using (es_admin()) with check (es_admin());
create policy admin on solicitudes_cambio for all using (es_admin()) with check (es_admin());
-- Los ven los alumnos inscritos y el maestro de la clase. Se crean solo con las funciones de abajo.
create policy leer on cambios_clase for select to authenticated
  using (exists (select 1 from bloques b where b.id = bloque_id and (inscrito_en(b.clase_id) or es_maestro_de(b.clase_id))));
create policy propias on solicitudes_cambio for select to authenticated
  using (de_maestro = auth.uid() or para_maestro = auth.uid());

-- Ayudantes ----------------------------------------------------------------------------------------

create function hora_mx() returns timestamp language sql stable as $$ select now() at time zone 'America/Mexico_City' $$;

create function grupo_de_bloque(b uuid) returns uuid
language sql stable security definer set search_path = public as $$
  select c.grupo_id from bloques bl join clases c on c.id = bl.clase_id where bl.id = b
$$;

-- "martes 10 de noviembre, 9:00 a 11:00 (Aula 18)"
create function texto_horario(f date, i time, t time, aula uuid) returns text
language sql stable security definer set search_path = public as $$
  select (array['lunes','martes','miércoles','jueves','viernes','sábado','domingo'])[extract(isodow from f)::int]
         || ' ' || extract(day from f) || ' de '
         || (array['enero','febrero','marzo','abril','mayo','junio','julio','agosto','septiembre','octubre','noviembre','diciembre'])[extract(month from f)::int]
         || ', ' || ltrim(to_char(i, 'HH24:MI'), '0') || ' a ' || ltrim(to_char(t, 'HH24:MI'), '0')
         || coalesce(' (' || (select nombre from aulas where id = aula) || ')', '')
$$;

-- Revisa que un bloque sea del maestro que llama y que la fecha caiga en su día, de hoy en adelante.
create function validar_sesion(b uuid, f date) returns bloques
language plpgsql stable security definer set search_path = public as $$
declare r bloques;
begin
  select * into r from bloques where id = b;
  if not found or not es_maestro_de(r.clase_id) then raise exception 'Esa clase no es tuya'; end if;
  if extract(isodow from f) <> r.dia then raise exception 'Esa clase no toca ese día'; end if;
  if f < hora_mx()::date then raise exception 'Esa fecha ya pasó'; end if;
  return r;
end $$;

-- Para elegir clases: todos los bloques del grupo de una clase, con materia y maestro.
create function bloques_del_grupo(p_clase uuid)
returns table (bloque_id uuid, clase_id uuid, materia text, maestro_id uuid, maestro text, dia smallint, inicio time, fin time, aula text)
language sql stable security definer set search_path = public as $$
  select bl.id, c.id, m.nombre, c.maestro_id, p.nombre, bl.dia, bl.inicio, bl.fin, a.nombre
  from bloques bl
  join clases c on c.id = bl.clase_id
  join materias m on m.id = c.materia_id
  left join perfiles p on p.id = c.maestro_id
  left join aulas a on a.id = bl.aula_id
  where c.grupo_id = (select grupo_id from clases where id = p_clase)
    and exists (select 1 from clases mia where mia.grupo_id = c.grupo_id and mia.maestro_id = auth.uid())
  order by bl.dia, bl.inicio
$$;

-- Horarios que quedaron libres en los próximos 14 días: clases canceladas de los grupos donde da clase el maestro.
create function huecos_libres()
returns table (bloque_id uuid, clase_id uuid, fecha date, materia text, grupo text, inicio time, fin time, aula text)
language sql stable security definer set search_path = public as $$
  select bl.id, c.id, av.fecha, m.nombre, g.nombre, bl.inicio, bl.fin, a.nombre
  from avisos av
  join clases c on c.id = av.clase_id
  join grupos g on g.id = c.grupo_id
  join materias m on m.id = c.materia_id
  join bloques bl on bl.clase_id = c.id and bl.dia = extract(isodow from av.fecha)
  left join aulas a on a.id = bl.aula_id
  where av.tipo = 'sin_clase'
    and av.fecha between hora_mx()::date and hora_mx()::date + 14
    and c.maestro_id is distinct from auth.uid()
    and exists (select 1 from clases mia where mia.grupo_id = c.grupo_id and mia.maestro_id = auth.uid())
    -- que nadie lo haya tomado ya
    and not exists (select 1 from cambios_clase k join bloques kb on kb.id = k.bloque_id join clases kc on kc.id = kb.clase_id
                    where kc.grupo_id = c.grupo_id and k.nueva_fecha = av.fecha and k.inicio < bl.fin and k.fin > bl.inicio)
  order by av.fecha, bl.inicio
$$;

-- Adelantar ---------------------------------------------------------------------------------------

create function adelantar_clase(p_hueco uuid, p_fecha date, p_mi_bloque uuid, p_mi_fecha date) returns cambios_clase
language plpgsql security definer set search_path = public as $$
declare
  h bloques;
  mia bloques;
  r cambios_clase;
begin
  mia := validar_sesion(p_mi_bloque, p_mi_fecha);
  select * into h from bloques where id = p_hueco;
  if not found or grupo_de_bloque(p_hueco) <> grupo_de_bloque(p_mi_bloque) then
    raise exception 'Ese horario no es de tu grupo';
  end if;
  if not exists (select 1 from huecos_libres() x where x.bloque_id = p_hueco and x.fecha = p_fecha) then
    raise exception 'Ese horario ya no está libre';
  end if;

  insert into cambios_clase (bloque_id, fecha, nueva_fecha, inicio, fin, aula_id, motivo, maestro_id)
  values (p_mi_bloque, p_mi_fecha, p_fecha, h.inicio, h.fin, h.aula_id, 'adelanto', auth.uid())
  returning * into r;

  insert into avisos (clase_id, maestro_id, tipo, fecha, texto)
  values (mia.clase_id, auth.uid(), 'mensaje', p_fecha,
          'Clase adelantada: será el ' || texto_horario(p_fecha, h.inicio, h.fin, h.aula_id)
          || case when p_mi_fecha <> p_fecha then ' en lugar del ' || texto_horario(p_mi_fecha, mia.inicio, mia.fin, mia.aula_id) else '' end);
  return r;
end $$;

-- Intercambio --------------------------------------------------------------------------------------

create function solicitar_intercambio(p_mi_bloque uuid, p_mi_fecha date, p_su_bloque uuid, p_su_fecha date, p_mensaje text default null)
returns solicitudes_cambio
language plpgsql security definer set search_path = public as $$
declare
  su bloques;
  otro uuid;
  r solicitudes_cambio;
begin
  perform validar_sesion(p_mi_bloque, p_mi_fecha);
  select * into su from bloques where id = p_su_bloque;
  select maestro_id into otro from clases where id = su.clase_id;
  if otro is null or otro = auth.uid() then raise exception 'Elige una clase de otro maestro'; end if;
  if grupo_de_bloque(p_su_bloque) <> grupo_de_bloque(p_mi_bloque) then raise exception 'Las dos clases deben ser del mismo grupo'; end if;
  if extract(isodow from p_su_fecha) <> su.dia or p_su_fecha < hora_mx()::date then raise exception 'Revisa la fecha de la otra clase'; end if;

  insert into solicitudes_cambio (de_maestro, para_maestro, bloque_de, fecha_de, bloque_para, fecha_para, mensaje)
  values (auth.uid(), otro, p_mi_bloque, p_mi_fecha, p_su_bloque, p_su_fecha, nullif(trim(p_mensaje), ''))
  returning * into r;
  return r;
end $$;

create function responder_intercambio(p_id uuid, p_acepta boolean) returns solicitudes_cambio
language plpgsql security definer set search_path = public as $$
declare
  s solicitudes_cambio;
  a bloques;
  b bloques;
begin
  select * into s from solicitudes_cambio where id = p_id for update;
  if not found or s.para_maestro <> auth.uid() then raise exception 'Esa solicitud no es para ti'; end if;
  if s.estado <> 'pendiente' then raise exception 'Esa solicitud ya se respondió'; end if;

  if p_acepta then
    if least(s.fecha_de, s.fecha_para) < hora_mx()::date then raise exception 'La fecha de esa solicitud ya pasó'; end if;
    select * into a from bloques where id = s.bloque_de;
    select * into b from bloques where id = s.bloque_para;
    if exists (select 1 from cambios_clase where (bloque_id = a.id and fecha = s.fecha_de) or (bloque_id = b.id and fecha = s.fecha_para)) then
      raise exception 'Alguna de las dos clases ya tiene un cambio ese día';
    end if;
    -- Cada clase toma el día, horario y aula de la otra.
    insert into cambios_clase (bloque_id, fecha, nueva_fecha, inicio, fin, aula_id, motivo, maestro_id) values
      (a.id, s.fecha_de, s.fecha_para, b.inicio, b.fin, b.aula_id, 'intercambio', s.de_maestro),
      (b.id, s.fecha_para, s.fecha_de, a.inicio, a.fin, a.aula_id, 'intercambio', s.para_maestro);
    insert into avisos (clase_id, maestro_id, tipo, fecha, texto) values
      (a.clase_id, s.de_maestro, 'mensaje', least(s.fecha_de, s.fecha_para),
       'Cambio de horario: esta clase será el ' || texto_horario(s.fecha_para, b.inicio, b.fin, b.aula_id)
       || ' en lugar del ' || texto_horario(s.fecha_de, a.inicio, a.fin, a.aula_id)),
      (b.clase_id, s.para_maestro, 'mensaje', least(s.fecha_de, s.fecha_para),
       'Cambio de horario: esta clase será el ' || texto_horario(s.fecha_de, a.inicio, a.fin, a.aula_id)
       || ' en lugar del ' || texto_horario(s.fecha_para, b.inicio, b.fin, b.aula_id));
  end if;

  update solicitudes_cambio set estado = case when p_acepta then 'aceptada' else 'rechazada' end
  where id = p_id returning * into s;
  return s;
end $$;

-- Asistencia con cambios: una clase movida se registra en su nuevo horario y aula, y ya no en el original.
create or replace function marcar_asistencia(p_token text) returns asistencias
language plpgsql security definer set search_path = public as $$
declare
  ahora timestamp := hora_mx();
  hoy date := ahora::date;
  v_bloque uuid;
  r asistencias;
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
  select t.id into v_bloque
  from hoy_toca t
  join clases c on c.id = t.clase_id
  join aula_qr q on q.aula_id = t.aula_id
  where q.token = p_token
    and c.maestro_id = auth.uid()
    and ahora::time between t.inicio - interval '15 minutes' and t.fin
  order by t.inicio
  limit 1;

  if v_bloque is null then
    raise exception 'No tienes clase en esta aula a esta hora';
  end if;

  insert into asistencias (bloque_id, maestro_id, fecha)
  values (v_bloque, auth.uid(), hoy)
  on conflict (bloque_id, fecha) do nothing
  returning * into r;

  if r.id is null then
    raise exception 'Ya registraste esta clase hoy';
  end if;
  return r;
end $$;
