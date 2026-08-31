-- Datos de prueba. Solo se ejecuta contra bases embebidas (H2, perfil "local") por
-- el comportamiento default de Spring Boot (spring.sql.init.mode=embedded).
INSERT INTO ciudadanos (nombre, email, telefono) VALUES ('Ana Torres', 'ana@example.com', '+56911111111');
INSERT INTO ciudadanos (nombre, email, telefono) VALUES ('Bruno Salinas', 'bruno@example.com', '+56922222222');

INSERT INTO areas_verdes (nombre, ubicacion, tipo, estado) VALUES ('Plaza de Armas', 'Centro', 'PLAZA', 'ACTIVA');
INSERT INTO areas_verdes (nombre, ubicacion, tipo, estado) VALUES ('Parque Bicentenario', 'Vitacura', 'PARQUE', 'ACTIVA');
INSERT INTO areas_verdes (nombre, ubicacion, tipo, estado) VALUES ('Jardín Los Aromos', 'Ñuñoa', 'JARDIN', 'ACTIVA');
