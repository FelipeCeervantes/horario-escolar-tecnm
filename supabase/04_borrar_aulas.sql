-- Borrar un aula ya no falla: los horarios y avisos que la usaban se quedan sin aula.
-- Correr una vez en Supabase > SQL Editor. Ya está incluido en schema.sql para instalaciones nuevas.

alter table bloques drop constraint bloques_aula_id_fkey,
  add constraint bloques_aula_id_fkey foreign key (aula_id) references aulas on delete set null;

alter table avisos drop constraint avisos_aula_id_fkey,
  add constraint avisos_aula_id_fkey foreign key (aula_id) references aulas on delete set null;
