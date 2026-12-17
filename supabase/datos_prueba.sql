-- Datos de prueba: 2 aulas, 3 materias, 1 grupo (código PRUEBA1) con clases toda la semana.
-- Correr DESPUÉS de schema.sql. Las clases quedan sin maestro: asígnalo en el panel (Clases).

insert into aulas (nombre) values ('Edificio A - 12'), ('Laboratorio 3');
insert into aula_qr (aula_id) select id from aulas;

insert into materias (clave, nombre) values
  ('SCD-1027', 'Tópicos Avanzados de Programación'),
  ('AEB-1011', 'Desarrollo de Aplicaciones Móviles'),
  ('ACF-0905', 'Ecuaciones Diferenciales');

insert into grupos (nombre, periodo, codigo) values ('5A ISC', 'AGO-DIC 2026', 'PRUEBA1');

insert into clases (materia_id, grupo_id, color)
select m.id, g.id, row_number() over (order by m.nombre)::int
from materias m cross join grupos g;

-- Cada materia de lunes a viernes en su propia hora: 7:00, 8:00 y 9:00 (cada una 1 h).
insert into bloques (clase_id, dia, inicio, fin, aula_id)
select c.id, d, make_time(6 + c.color, 0, 0), make_time(7 + c.color, 0, 0),
       (select id from aulas order by nombre limit 1)
from clases c cross join generate_series(1, 5) d;

-- Para hacerte admin: regístrate en la app con tu correo y luego corre (con tu correo):
-- update perfiles set rol = 'admin' where id = (select id from auth.users where email = 'tucorreo@tlajomulco.tecnm.mx');
