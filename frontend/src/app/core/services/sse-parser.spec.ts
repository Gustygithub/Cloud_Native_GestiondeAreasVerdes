import { SseParser } from './sse-parser';

describe('SseParser', () => {
  let parser: SseParser;

  beforeEach(() => (parser = new SseParser()));

  it('parsea un mensaje completo con event, data e id', () => {
    const msgs = parser.push('id: 7\nevent: metricas\ndata: {"a":1}\n\n');
    expect(msgs).toEqual([{ evento: 'metricas', datos: '{"a":1}', id: '7' }]);
  });

  it('usa "message" cuando no viene event', () => {
    expect(parser.push('data: hola\n\n')[0].evento).toBe('message');
  });

  it('acumula trozos que cortan líneas y mensajes a la mitad', () => {
    expect(parser.push('event: metr')).toEqual([]);
    expect(parser.push('icas\ndata: {"tot')).toEqual([]);
    expect(parser.push('al":5}\n')).toEqual([]);
    const msgs = parser.push('\nevent: metricas\ndata: 2\n\n');
    expect(msgs.map(m => m.datos)).toEqual(['{"total":5}', '2']);
  });

  it('une varias líneas data con salto de línea', () => {
    expect(parser.push('data: uno\ndata: dos\n\n')[0].datos).toBe('uno\ndos');
  });

  it('ignora comentarios/heartbeats y bloques sin data', () => {
    expect(parser.push(': ping\n\nevent: solo-evento\n\n')).toEqual([]);
    // El "event" sin data no se arrastra al siguiente mensaje.
    expect(parser.push('data: x\n\n')[0].evento).toBe('message');
  });

  it('soporta \\r\\n aunque el \\r y el \\n lleguen en trozos distintos', () => {
    expect(parser.push('event: metricas\r\ndata: 1\r')).toEqual([]);
    const msgs = parser.push('\n\r\n');
    expect(msgs).toEqual([{ evento: 'metricas', datos: '1', id: null }]);
  });

  it('respeta el valor sin espacio tras los dos puntos y conserva los dos puntos internos', () => {
    expect(parser.push('data:{"hora":"10:00"}\n\n')[0].datos).toBe('{"hora":"10:00"}');
  });

  it('reiniciar descarta lo pendiente', () => {
    parser.push('data: incompleto');
    parser.reiniciar();
    expect(parser.push('\n\n')).toEqual([]);
  });
});
