# Sistema de diseño — Áreas Verdes Ciudadanas (MASTER)

Fuente de verdad visual del frontend. Generado con la skill **ui-ux-pro-max**
(`.claude/skills/ui-ux-pro-max`), a partir de:

- `--domain product "government public service civic"` → **Government/Public Service**:
  estilo *Accessible & Ethical + Minimalism & Swiss*, dashboard ejecutivo, alto contraste.
- `--domain color "environmental sustainability nature civic"` → combinación de
  *Government Portal* (servicio + accesibilidad) y *Plant Care / Nature green* (marca verde).
- `--domain chart "real-time monitoring dashboard"` → *Streaming Area Chart* con valor actual,
  texto de estado y alternativa en tabla (no depender solo del color).

Las páginas pueden tener reglas propias en `pages/<pagina>.md`; si existen, prevalecen sobre este archivo.

## Identidad

| Elemento | Decisión |
|---|---|
| Concepto | **Verde Cívico**: servicio público confiable, con la naturaleza como marca |
| Logo | Pin de mapa (lugar de la comuna) con una hoja (área verde) y un brote lima. Componente `app-logo` y `public/logo.svg` (favicon) |
| Íconos | SVG en línea estilo Lucide (`app-icon`), trazo 2px, `currentColor`. **Nunca emojis como íconos** |
| Tono | Claro, directo, en español de Chile; verbos de acción en botones |

## Color (tokens en `frontend/src/styles.scss`)

| Token | Valor | Uso | Contraste |
|---|---|---|---|
| `--color-primary` / `--green-600` | `#15803d` | Botón primario, foco, enlaces activos | 5.0:1 con blanco |
| `--green-700` | `#166534` | Enlaces, texto de marca | 7.1:1 sobre blanco |
| `--green-900` | `#0b3d22` | Títulos, sidebar | 12:1 |
| `--color-accent` / `--lime` | `#a3e635` | CTA destacado, acento del logo — **siempre con texto `--green-950`** | 12:1 |
| `--sun` | `#b45309` | Destacados cálidos / advertencias suaves | 5.0:1 |
| `--teal` | `#0f766e` | Datos y streaming (Kafka) | 5.5:1 |
| `--ink` | `#0f1f17` | Texto principal | 17:1 |
| `--muted` | `#4b5d53` | Texto secundario | 6.6:1 |
| `--bg` / `--surface` / `--surface-2` | `#f5f8f4` / `#fff` / `#eef4ef` | Fondos | — |
| `--line` / `--line-strong` | `#dfe7e1` / `#c5d3c9` | Bordes (inputs usan `line-strong`) | — |

Estados (texto ≥ 4.5:1 sobre su fondo, siempre con punto + texto, nunca solo color):
pendiente `#92400e/#fef3c7`, en revisión `#1d4ed8/#dbeafe`, en mantenimiento `#6d28d9/#ede9fe`,
resuelto `#166534/#dcfce7`, error `#b91c1c/#fee2e2`, info `#0f766e/#ccfbf1`.

## Tipografía

- Títulos: **Lexend** 600/700 (diseñada para legibilidad), `text-wrap: balance`.
- Cuerpo: **Atkinson Hyperlegible** 400/700, **16px**, interlineado 1.55.
- Etiquetas de formulario: 0.82rem, 700, mayúsculas con tracking 0.04em, siempre visibles.

## Espaciado, forma y elevación

- Escala 4px: `--space-1..8` = 4, 8, 12, 16, 24, 32, 48, 64.
- Radios: 10px (inputs), 16px (tarjetas), 24px (bloques hero), 999px (botones/badges).
- Sombras con matiz verde (`--shadow-sm`, `--shadow`, `--shadow-lg`).

## Interacción y accesibilidad (obligatorio)

- Objetivos táctiles ≥ 44×44px (`.btn` tiene `min-height: 44px`; `.btn-sm` 36px solo en tablas densas).
- Foco visible: `outline: 3px solid var(--color-ring)`; nunca quitarlo.
- `prefers-reduced-motion` respetado globalmente; transiciones 150–220ms con `--ease-out`.
- Enlace "Saltar al contenido" (`.skip-link`) y `<main id="contenido">`.
- Íconos decorativos `aria-hidden`; botones solo-ícono con `aria-label`.
- Estados de carga/errores anunciados con `role="status"` / `role="alert"`.
- Responsive probado en 375, 768, 1024 y 1440px, sin scroll horizontal.

## Movimiento

El movimiento comunica (entrada, cambio de dato, feedback); no decora. Nada en bucle salvo `.live-dot`.

- Tokens: `--dur-fast` 150ms (salidas, press), `--dur` 220ms, `--dur-slow` 320ms (entradas);
  `--ease-out` para entrar, `--ease-in` para salir, `--ease-spring` para un rebote leve. La salida es más rápida que la entrada.
- Solo `transform` y `opacity` (los colores de `.badge` hacen transición de pintura, sin layout).
- Rutas: View Transitions API (`withViewTransitions()`); menú y barra superior quietos, el contenido hace fade + slide corto.
- CSS: hover/press en `.btn`, aparición de `.alert`, cambio de color de `.badge`.
- GSAP (cargado con `import()` dinámico, fuera del bundle inicial) vía `shared/motion`:
  `appReveal` (entrada escalonada / ScrollTrigger en la landing), `appCountUp` (conteo de KPIs, valor final
  en `.sr-only` para lectores de pantalla), `appShiftIn` (desplazamiento del gráfico de streaming).
- `prefers-reduced-motion`: `gsap.matchMedia()` + CSS; se muestra el estado final sin animar.
- Limpieza en `ngOnDestroy` (`matchMedia.revert()`, `tween.kill()`); GSAP corre fuera de la zona de Angular.
- No usar `@angular/animations` para trabajo nuevo.

## Componentes base

`.btn` (`-primary`, `-lime`, `-ghost`, `-outline`, `-danger`, `-sm`, `-block`), `.card`, `.card-title`,
`.icon-chip` (`sun`, `teal`, `violet`, `red`), `.badge-*`, `table.data`, `.alert` (`-ok`, `-info`, `-warn`),
`.live-dot`, `.sr-only`, `.skip-link`, `app-icon`, `app-logo`.

## Evitar

Emojis como íconos · gradientes morado/rosa · texto gris sobre gris · color como único indicador ·
placeholders como etiqueta · animar width/height · hex sueltos en componentes (usar tokens).
