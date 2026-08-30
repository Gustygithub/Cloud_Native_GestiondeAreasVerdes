-- Datos de prueba. Solo se ejecuta contra bases embebidas (H2, perfil "local") por
-- el comportamiento default de Spring Boot (spring.sql.init.mode=embedded).
INSERT INTO clientes (nombre, email, telefono) VALUES ('Ana Torres', 'ana@example.com', '+56911111111');
INSERT INTO clientes (nombre, email, telefono) VALUES ('Bruno Salinas', 'bruno@example.com', '+56922222222');

INSERT INTO productos (nombre, precio, stock) VALUES ('Filtro de aire', 15990, 25);
INSERT INTO productos (nombre, precio, stock) VALUES ('Aceite 10W40 (1L)', 8990, 40);
INSERT INTO productos (nombre, precio, stock) VALUES ('Pastillas de freno', 24990, 15);
