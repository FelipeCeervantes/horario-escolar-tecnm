-- Borrar mi cuenta (lo exige Google Play a toda app donde se crean cuentas).
-- Se borra el usuario y con él su perfil, sus inscripciones y sus teléfonos registrados.
-- Los registros de la escuela (asistencias, avisos y clases de un maestro) se conservan, pero sin su nombre.
-- Correr una vez en Supabase > SQL Editor. Ya está incluido en schema.sql para instalaciones nuevas.

alter table clases drop constraint clases_maestro_id_fkey,
  add constraint clases_maestro_id_fkey foreign key (maestro_id) references perfiles on delete set null;

alter table asistencias alter column maestro_id drop not null,
  drop constraint asistencias_maestro_id_fkey,
  add constraint asistencias_maestro_id_fkey foreign key (maestro_id) references perfiles on delete set null;

alter table avisos alter column maestro_id drop not null,
  drop constraint avisos_maestro_id_fkey,
  add constraint avisos_maestro_id_fkey foreign key (maestro_id) references perfiles on delete set null;

create or replace function borrar_mi_cuenta() returns void
language plpgsql security definer set search_path = public as $$
begin
  if auth.uid() is null then
    raise exception 'Inicia sesión para borrar tu cuenta';
  end if;
  delete from auth.users where id = auth.uid();
end $$;
