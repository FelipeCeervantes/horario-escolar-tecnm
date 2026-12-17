-- Avisos push: cada teléfono Android registra aquí su token de Firebase al iniciar sesión.
-- La función "avisar" (supabase/functions/avisar) los lee para mandar los avisos y tareas nuevas.
-- Correr una vez en Supabase > SQL Editor. Ya está incluido en schema.sql para instalaciones nuevas.

create table push_tokens (
  token       text primary key,
  usuario_id  uuid not null references perfiles on delete cascade,
  plataforma  text not null default 'android',
  actualizado timestamptz not null default now()
);

-- Cada quien solo ve y maneja los tokens de sus propios teléfonos. La función usa la llave de servicio.
alter table push_tokens enable row level security;
create policy propios on push_tokens for all to authenticated
  using (usuario_id = auth.uid()) with check (usuario_id = auth.uid());
