-- Jefes de grupo (versión limitada). El admin elige un jefe por grupo entre sus alumnos.
-- El jefe puede mandar avisos a su grupo y abrir votaciones. NO puede anular clases: eso sigue siendo solo del maestro.
-- Los alumnos del grupo los ven, votan una vez (pueden cambiar su voto mientras siga abierta) y ven los resultados,
-- pero nadie ve quién votó qué.

alter table grupos add column jefe_id uuid references perfiles on delete set null;

create function es_jefe_de(g uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from grupos where id = g and jefe_id = auth.uid())
$$;

-- Alumno inscrito en alguna clase del grupo, o maestro de alguna de sus clases.
create function en_grupo(g uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from inscripciones i join clases c on c.id = i.clase_id where c.grupo_id = g and i.alumno_id = auth.uid())
      or exists (select 1 from clases where grupo_id = g and maestro_id = auth.uid())
$$;

-- Un aviso del jefe; si trae opciones, es una votación.
create table avisos_grupo (
  id       uuid primary key default gen_random_uuid(),
  grupo_id uuid not null references grupos on delete cascade,
  autor_id uuid references perfiles on delete set null,
  texto    text not null check (length(btrim(texto)) between 1 and 500),
  opciones text[] check (opciones is null or (array_length(opciones, 1) between 2 and 6
                         and length(array_to_string(opciones, '')) <= 600 and not ('' = any (opciones)))),
  cierra   timestamptz,                         -- solo votaciones; vacío = abierta hasta que el jefe la borre
  creado   timestamptz not null default now()
);

create table votos (
  aviso_id  uuid references avisos_grupo on delete cascade,
  alumno_id uuid references perfiles on delete cascade,
  opcion    smallint not null,
  primary key (aviso_id, alumno_id)
);

alter table avisos_grupo enable row level security;
alter table votos enable row level security;

create policy admin on avisos_grupo for all using (es_admin()) with check (es_admin());
create policy admin on votos for all using (es_admin()) with check (es_admin());

-- Cada aviso manda notificación a todo el grupo: máximo 5 por hora para que nadie haga spam.
create function pocos_avisos() returns boolean
language sql stable security definer set search_path = public as $$
  select count(*) < 5 from avisos_grupo where autor_id = auth.uid() and creado > now() - interval '1 hour'
$$;

-- La app no escoge la fecha del aviso (si no, uno con fecha futura se quedaría arriba para siempre).
revoke insert, update on avisos_grupo from anon, authenticated;
grant insert (grupo_id, autor_id, texto, opciones, cierra) on avisos_grupo to authenticated;

create policy leer on avisos_grupo for select to authenticated using (en_grupo(grupo_id) or es_jefe_de(grupo_id));
create policy jefe_crea on avisos_grupo for insert to authenticated
  with check (es_jefe_de(grupo_id) and autor_id = auth.uid() and pocos_avisos());
create policy jefe_borra on avisos_grupo for delete to authenticated using (es_jefe_de(grupo_id) and autor_id = auth.uid());

-- Cada quien solo ve su propio voto; votar es con votar() y los totales con resultados().
create policy propio on votos for select to authenticated using (alumno_id = auth.uid());

create function votar(p_aviso uuid, p_opcion int) returns void
language plpgsql security definer set search_path = public as $$
declare a avisos_grupo;
begin
  select * into a from avisos_grupo where id = p_aviso;
  if not found or a.opciones is null then raise exception 'Esa votación no existe'; end if;
  if a.cierra is not null and a.cierra <= now() then raise exception 'La votación ya cerró'; end if;
  if p_opcion < 0 or p_opcion >= array_length(a.opciones, 1) then raise exception 'Opción no válida'; end if;
  if not exists (select 1 from inscripciones i join clases c on c.id = i.clase_id
                 where c.grupo_id = a.grupo_id and i.alumno_id = auth.uid()) then
    raise exception 'Solo los alumnos del grupo pueden votar';
  end if;
  insert into votos (aviso_id, alumno_id, opcion) values (p_aviso, auth.uid(), p_opcion)
  on conflict (aviso_id, alumno_id) do update set opcion = excluded.opcion;
end $$;

-- Cuántos votos lleva cada opción (sin decir quién).
create function resultados(p_aviso uuid) returns table (opcion int, votos bigint)
language sql stable security definer set search_path = public as $$
  select v.opcion::int, count(*) from votos v join avisos_grupo a on a.id = v.aviso_id
  where v.aviso_id = p_aviso and (en_grupo(a.grupo_id) or es_jefe_de(a.grupo_id) or es_admin())
  group by v.opcion
$$;

-- Los grupos donde soy jefe (para mostrar "Avisar a mi grupo" en la app).
create function mis_grupos_jefe() returns table (id uuid, nombre text)
language sql stable security definer set search_path = public as $$
  select id, nombre from grupos where jefe_id = auth.uid() order by nombre
$$;

-- Para el panel: los alumnos inscritos en alguna clase del grupo (candidatos a jefe).
create function alumnos_del_grupo(p_grupo uuid) returns table (id uuid, nombre text, num_control text)
language sql stable security definer set search_path = public as $$
  select distinct p.id, p.nombre, p.num_control from perfiles p
  join inscripciones i on i.alumno_id = p.id join clases c on c.id = i.clase_id
  where c.grupo_id = p_grupo and p.rol = 'alumno' and es_admin()
  order by p.nombre
$$;
