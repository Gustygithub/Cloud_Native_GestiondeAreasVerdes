# Refactor: AreasVerdes → Gestión de Áreas Verdes Ciudadanas

## Contexto
El proyecto base (backend Spring Boot + frontend Angular con MSAL, seguridad JWT,
API Gateway) está funcional. Se debe cambiar el **dominio de negocio**, manteniendo
intacta toda la arquitectura de seguridad, autenticación e infraestructura.

**No modificar:** SecurityConfig, AzureAdJwtAuthenticationConverter, RestAuthEntryPoint,
RestAccessDeniedHandler, configuración MSAL (auth-config.ts, app.config.ts), MsalGuard,
MsalInterceptor, estructura de microservicios, conexión a base de datos, API Gateway.

**Sí modificar:** entidades de dominio, repositorios, servicios, controladores, DTOs,
vistas del frontend, y los roles usados en `@PreAuthorize` / MSAL.

---

## Nuevo dominio: Gestión de Áreas Verdes

Ciudadanos reportan problemas en plazas o parques. El administrador gestiona las áreas,
revisa los reportes y programa mantenimientos.

### Mapeo de entidades (reemplazar)

| Entidad anterior | Entidad nueva | Notas |
|---|---|---|
| Cliente | Ciudadano | Usuario que reporta problemas |
| Producto | AreaVerde | Plaza o parque (nombre, ubicación, tipo, estado) |
| Pedido | Reporte | Problema reportado por un ciudadano sobre un AreaVerde |
| ItemPedido | Mantenimiento | Tarea programada por el admin para resolver uno o más Reportes |

### Campos sugeridos por entidad

**Ciudadano**
- id, nombre, email (vinculado al claim del JWT), teléfono (opcional)

**AreaVerde**
- id, nombre, ubicación (dirección o coordenadas), tipo (plaza/parque/jardín), estado (activa/en mantenimiento)

**Reporte**
- id, ciudadano (FK), areaVerde (FK), descripción, categoría (ej: basura, poda, iluminación, juegos dañados),
  fecha de creación, estado (pendiente/en revisión/en mantenimiento/resuelto)

**Mantenimiento**
- id, areaVerde (FK), reportes asociados (relación), fecha programada, estado (programado/en curso/completado),
  responsable (opcional)

### Roles (reemplazar en Azure AD y en el código)

| Rol anterior | Rol nuevo | Permisos |
|---|---|---|
| User | Ciudadano | Crear reportes, ver estado de sus propios reportes |
| Admin | Admin | Ver/gestionar áreas verdes, revisar todos los reportes, programar mantenimientos |

### Endpoints backend sugeridos

- `POST /api/reportes` — Ciudadano crea un reporte
- `GET /api/reportes/mios` — Ciudadano ve sus reportes
- `GET /api/reportes` — Admin ve todos los reportes
- `GET /api/areas-verdes` — Listado de áreas (ambos roles)
- `POST /api/areas-verdes` — Admin crea/edita áreas
- `POST /api/mantenimientos` — Admin programa mantenimiento
- `PATCH /api/reportes/{id}/estado` — Admin actualiza estado de un reporte

### Frontend (vistas a renombrar/ajustar)

- Home: sin cambios estructurales, solo textos/labels
- Pedidos → **Reportes**: formulario de creación de reporte (ciudadano), listado con estado
- Nueva vista (o extensión): **Panel Admin** con gestión de áreas verdes y mantenimientos

---

## Instrucción para Claude Code

Refactoriza el dominio del proyecto según la tabla de mapeo de entidades de arriba.
Renombra clases, repositorios, servicios, controladores y DTOs. Actualiza los roles
usados en `@PreAuthorize` (backend) y en las validaciones de rol del frontend, de
`User`/`Admin` a `Ciudadano`/`Admin`. Ajusta las vistas Angular y sus rutas para
reflejar el nuevo dominio (Reportes en vez de Pedidos, más un panel de Áreas Verdes
para el rol Admin). No toques la configuración de seguridad, MSAL, ni la infraestructura
ya construida — solo el modelo de negocio y lo que dependa directamente de él.
