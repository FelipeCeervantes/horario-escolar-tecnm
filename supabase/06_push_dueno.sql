-- El teléfono siempre queda a nombre de quien tiene la sesión abierta.
-- Antes, si un alumno y luego un maestro entraban en el mismo teléfono, el token se quedaba a nombre del
-- alumno (los permisos no dejan cambiar una fila ajena) y al maestro le llegaban los avisos de ese alumno.
-- Correr una vez en Supabase > SQL Editor. Ya está incluido en schema.sql para instalaciones nuevas.

create or replace function registrar_push(p_token text, p_plataforma text default 'android') returns void
language sql security definer set search_path = public as $$
  insert into push_tokens (token, usuario_id, plataforma, actualizado)
  values (p_token, auth.uid(), p_plataforma, now())
  on conflict (token) do update set usuario_id = auth.uid(), plataforma = excluded.plataforma, actualizado = now();
$$;
