-- Los alumnos pueden ver cuándo llegó el maestro a SUS clases (para el aviso "el maestro ya llegó").
-- Correr una vez en Supabase > SQL Editor. Ya está incluido en schema.sql para instalaciones nuevas.

create policy alumnos_ven on asistencias for select to authenticated
  using (exists (select 1 from bloques b where b.id = bloque_id and inscrito_en(b.clase_id)));
