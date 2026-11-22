import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { CountUpDirective } from './count-up.directive';
import { MotionService } from './motion.service';
import { crearGsapFalso, crearMotionFalso } from './motion.testing';
import { CLASE_PENDIENTE, RevealDirective } from './reveal.directive';
import { ShiftInDirective } from './shift-in.directive';

@Component({
  standalone: true,
  imports: [RevealDirective, CountUpDirective, ShiftInDirective],
  template: `
    <ol id="lista" appReveal><li>a</li><li>b</li><li>c</li></ol>
    <div id="hero" appReveal="load" [revealChildren]="false"><p>hola</p></div>
    <strong id="kpi" [appCountUp]="valor()"></strong>
    <svg><g id="grafico" [appShiftIn]="muestra()" [shiftBy]="10"></g></svg>
    @if (mostrar()) { <ul id="temporal" appReveal><li>x</li></ul> }
  `
})
class AnfitrionComponent {
  readonly valor = signal<number | null>(0);
  readonly muestra = signal<number | null>(0);
  readonly mostrar = signal(true);
}

const esperarMicrotareas = () => new Promise(r => setTimeout(r));

function montar(motion: MotionService): ComponentFixture<AnfitrionComponent> {
  TestBed.configureTestingModule({
    imports: [AnfitrionComponent],
    providers: [{ provide: MotionService, useValue: motion }]
  });
  const fixture = TestBed.createComponent(AnfitrionComponent);
  fixture.detectChanges();
  return fixture;
}

const $ = (f: ComponentFixture<unknown>, sel: string) => (f.nativeElement as HTMLElement).querySelector(sel) as HTMLElement;

describe('shared/motion', () => {
  describe('appReveal', () => {
    it('anima los hijos con escalonado y ScrollTrigger, y quita la clase de espera', async () => {
      const gsap = crearGsapFalso();
      const motion = crearMotionFalso({ gsap });
      const f = montar(motion);
      expect($(f, '#lista').classList).toContain(CLASE_PENDIENTE);

      await esperarMicrotareas();

      expect(motion.load).toHaveBeenCalledWith({ scroll: true });
      const llamada = gsap.from.calls.all().find(c => Array.isArray(c.args[0]) && c.args[0].length === 3)!;
      expect(llamada).toBeDefined();
      const vars = llamada.args[1];
      expect(vars.opacity).toBe(0);
      expect(vars.stagger).toBeGreaterThan(0);
      expect(vars.scrollTrigger.trigger).toBe($(f, '#lista'));
      // Solo propiedades de composición: nada de width/height/top/left.
      expect(Object.keys(vars)).not.toContain('height');
      expect($(f, '#lista').classList).not.toContain(CLASE_PENDIENTE);
    });

    it('en modo "load" anima el elemento completo sin ScrollTrigger', async () => {
      const gsap = crearGsapFalso();
      const f = montar(crearMotionFalso({ gsap }));
      await esperarMicrotareas();
      const llamada = gsap.from.calls.all().find(c => c.args[0] === $(f, '#hero'))!;
      expect(llamada.args[1].scrollTrigger).toBeUndefined();
    });

    it('con reduced-motion no oculta ni carga GSAP: estado final inmediato', async () => {
      const motion = crearMotionFalso({ reducido: true, gsap: crearGsapFalso() });
      const f = montar(motion);
      await esperarMicrotareas();
      expect($(f, '#lista').classList).not.toContain(CLASE_PENDIENTE);
      expect(motion.load).not.toHaveBeenCalled();
    });

    it('si GSAP no carga, muestra el contenido igual', async () => {
      const f = montar(crearMotionFalso({ gsap: null }));
      await esperarMicrotareas();
      expect($(f, '#lista').classList).not.toContain(CLASE_PENDIENTE);
    });

    it('revierte su matchMedia (tweens y ScrollTriggers) al destruirse', async () => {
      const gsap = crearGsapFalso();
      const f = montar(crearMotionFalso({ gsap }));
      await esperarMicrotareas();
      const antes = gsap.revert.calls.count();
      f.componentInstance.mostrar.set(false);
      f.detectChanges();
      expect(gsap.revert.calls.count()).toBe(antes + 1);
    });
  });

  describe('appCountUp', () => {
    it('anima hasta el valor nuevo y deja el valor final para lectores de pantalla', async () => {
      const gsap = crearGsapFalso();
      const f = montar(crearMotionFalso({ gsap }));
      f.componentInstance.valor.set(42);
      f.detectChanges();
      await esperarMicrotareas();

      const kpi = $(f, '#kpi');
      expect(gsap.to).toHaveBeenCalled();
      expect(kpi.querySelector('[aria-hidden="true"]')?.textContent).toBe('42');
      expect(kpi.querySelector('.sr-only')?.textContent).toBe('42');
    });

    it('con reduced-motion pinta el valor al tiro sin GSAP', async () => {
      const motion = crearMotionFalso({ reducido: true });
      const f = montar(motion);
      f.componentInstance.valor.set(7);
      f.detectChanges();
      expect($(f, '#kpi').querySelector('[aria-hidden="true"]')?.textContent).toBe('7');
      expect(motion.load).not.toHaveBeenCalled();
    });

    it('trata null como 0 y redondea decimales', () => {
      const f = montar(crearMotionFalso({ reducido: true }));
      f.componentInstance.valor.set(null);
      f.detectChanges();
      expect($(f, '#kpi .sr-only').textContent).toBe('0');
      f.componentInstance.valor.set(3.6);
      f.detectChanges();
      expect($(f, '#kpi .sr-only').textContent).toBe('4');
    });
  });

  describe('appShiftIn', () => {
    it('desplaza el gráfico solo cuando llega una muestra nueva', async () => {
      const gsap = crearGsapFalso();
      const f = montar(crearMotionFalso({ gsap }));
      await esperarMicrotareas();
      expect(gsap.fromTo).not.toHaveBeenCalled();

      f.componentInstance.muestra.set(1);
      f.detectChanges();
      await esperarMicrotareas();
      expect(gsap.fromTo).toHaveBeenCalledWith($(f, '#grafico'), { x: 10 }, jasmine.objectContaining({ x: 0 }));
    });

    it('no anima en pausa (null) ni al reanudar', async () => {
      const gsap = crearGsapFalso();
      const f = montar(crearMotionFalso({ gsap }));
      f.componentInstance.muestra.set(null);
      f.detectChanges();
      f.componentInstance.muestra.set(5);
      f.detectChanges();
      await esperarMicrotareas();
      expect(gsap.fromTo).not.toHaveBeenCalled();
    });

    it('con reduced-motion no anima', async () => {
      const gsap = crearGsapFalso();
      const f = montar(crearMotionFalso({ reducido: true, gsap }));
      f.componentInstance.muestra.set(1);
      f.detectChanges();
      await esperarMicrotareas();
      expect(gsap.fromTo).not.toHaveBeenCalled();
    });
  });
});

describe('MotionService', () => {
  it('carga GSAP real una sola vez (import dinámico) y registra ScrollTrigger a pedido', async () => {
    const motion = TestBed.inject(MotionService);
    const g1 = await motion.load();
    const g2 = await motion.load({ scroll: true });
    expect(g1).toBeTruthy();
    expect(g2).toBe(g1);
    expect(typeof g1!.to).toBe('function');
    const { ScrollTrigger } = await import('gsap/ScrollTrigger');
    expect((g1!.core as unknown as { globals(): Record<string, unknown> }).globals()['ScrollTrigger']).toBe(ScrollTrigger);
  });
});
