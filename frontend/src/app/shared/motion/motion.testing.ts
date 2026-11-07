import { MotionService } from './motion.service';

/** GSAP falso para specs: registra las llamadas y ejecuta onUpdate/onComplete al instante. */
export function crearGsapFalso() {
  const revert = jasmine.createSpy('revert');
  const kill = jasmine.createSpy('kill');
  const gsap = {
    revert,
    kill,
    from: jasmine.createSpy('from').and.returnValue({ kill }),
    fromTo: jasmine.createSpy('fromTo').and.returnValue({ kill }),
    to: jasmine.createSpy('to').and.callFake((proxy: { v: number }, vars: { v: number; onUpdate?: () => void; onComplete?: () => void }) => {
      proxy.v = vars.v;
      vars.onUpdate?.();
      vars.onComplete?.();
      return { kill };
    }),
    matchMedia: jasmine.createSpy('matchMedia').and.returnValue({
      add: (_query: string, fn: () => void) => fn(),
      revert
    })
  };
  return gsap;
}

/** Sustituto de MotionService: sin red ni GSAP real, y con reduced-motion configurable. */
export function crearMotionFalso(opciones: { reducido?: boolean; gsap?: unknown } = {}) {
  return {
    reducedMotion: () => opciones.reducido ?? false,
    load: jasmine.createSpy('load').and.callFake(() => Promise.resolve(opciones.gsap ?? null)),
    outside: <T>(fn: () => T) => fn()
  } as unknown as MotionService & { load: jasmine.Spy };
}
