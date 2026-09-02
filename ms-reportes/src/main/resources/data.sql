-- Datos de prueba (solo H2, perfil "local"). Los area_verde_id referencian áreas que
-- viven en ms-areas (1,2,3); el nombre se guarda como snapshot.
INSERT INTO ciudadanos (nombre, email, telefono) VALUES ('Ana Torres', 'ana@example.com', '+56911111111');
INSERT INTO ciudadanos (nombre, email, telefono) VALUES ('Bruno Salinas', 'bruno@example.com', '+56922222222');

INSERT INTO reportes (ciudadano_id, area_verde_id, area_verde_nombre, descripcion, categoria, estado, fecha_creacion, creado_por)
VALUES (1, 1, 'Plaza de Armas', 'Basura acumulada junto a los juegos', 'BASURA', 'PENDIENTE', CURRENT_TIMESTAMP, 'ana@example.com');
INSERT INTO reportes (ciudadano_id, area_verde_id, area_verde_nombre, descripcion, categoria, estado, fecha_creacion, creado_por)
VALUES (1, 2, 'Parque Bicentenario', 'Árboles necesitan poda urgente', 'PODA', 'EN_REVISION', CURRENT_TIMESTAMP, 'ana@example.com');
INSERT INTO reportes (ciudadano_id, area_verde_id, area_verde_nombre, descripcion, categoria, estado, fecha_creacion, creado_por)
VALUES (2, 3, 'Jardín Los Aromos', 'Luminaria del sector norte quemada', 'ILUMINACION', 'PENDIENTE', CURRENT_TIMESTAMP, 'bruno@example.com');
