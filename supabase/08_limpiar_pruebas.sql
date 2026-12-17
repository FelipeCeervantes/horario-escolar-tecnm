-- Quita los datos de prueba antes de abrir la app a todos (correr una vez, cuando ya no se necesiten).
-- Borra el grupo PRUEBA1 con sus clases, horarios, inscripciones y avisos, las aulas de ejemplo y sus
-- materias si ya nadie las usa. No toca el horario real (7AS ni otros grupos).

delete from grupos where codigo = 'PRUEBA1';
delete from aulas where nombre in ('Edificio A - 12', 'Laboratorio 3', 'ejemplo');
delete from materias m
where clave in ('SCD-1027', 'AEB-1011', 'ACF-0905')
  and not exists (select 1 from clases c where c.materia_id = m.id);
