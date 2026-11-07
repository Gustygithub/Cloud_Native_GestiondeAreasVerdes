/** Un mensaje Server-Sent Events ya completo (terminado por línea en blanco). */
export interface MensajeSse {
  /** Valor de "event:"; "message" si el servidor no lo indicó (igual que EventSource). */
  evento: string;
  /** Líneas "data:" unidas con "\n". */
  datos: string;
  id: string | null;
}

/**
 * Parser incremental de text/event-stream (WHATWG HTML §9.2).
 *
 * Se alimenta con trozos arbitrarios del cuerpo (pueden cortar una línea o un mensaje a
 * la mitad) y devuelve solo los mensajes completos; el resto queda en el buffer hasta el
 * próximo trozo. Soporta finales de línea \n, \r\n y \r, comentarios (": ping"),
 * varias líneas "data:" por mensaje y el espacio opcional después de los dos puntos.
 *
 * Existe porque el stream de ms-metricas está protegido con JWT: EventSource no permite
 * enviar el header Authorization, así que se lee con HttpClient (y su MsalInterceptor)
 * y este parser reemplaza al de EventSource.
 */
export class SseParser {
  private buffer = '';
  private evento = '';
  private datos: string[] = [];
  private id: string | null = null;
  /** Si el último trozo terminó en "\r", un "\n" al inicio del siguiente es parte del mismo fin de línea. */
  private ultimoFueCr = false;

  push(trozo: string): MensajeSse[] {
    if (!trozo) return [];
    if (this.ultimoFueCr && trozo.startsWith('\n')) {
      trozo = trozo.slice(1);
    }
    this.buffer += trozo;
    this.ultimoFueCr = this.buffer.endsWith('\r');

    const mensajes: MensajeSse[] = [];
    const finDeLinea = /\r\n|\r|\n/g;
    let inicio = 0;
    let m: RegExpExecArray | null;
    while ((m = finDeLinea.exec(this.buffer)) !== null) {
      // Un "\r" al final del buffer podría ser la mitad de un "\r\n": se procesa igual
      // (ultimoFueCr descarta el "\n" que llegue después).
      const linea = this.buffer.slice(inicio, m.index);
      inicio = m.index + m[0].length;
      const msg = this.procesarLinea(linea);
      if (msg) mensajes.push(msg);
    }
    this.buffer = this.buffer.slice(inicio);
    return mensajes;
  }

  /** Descarta el estado (al reconectar se empieza un stream nuevo). */
  reiniciar(): void {
    this.buffer = '';
    this.evento = '';
    this.datos = [];
    this.id = null;
    this.ultimoFueCr = false;
  }

  private procesarLinea(linea: string): MensajeSse | null {
    if (linea === '') {
      return this.despachar();
    }
    if (linea.startsWith(':')) {
      return null; // comentario / heartbeat
    }
    const dosPuntos = linea.indexOf(':');
    const campo = dosPuntos === -1 ? linea : linea.slice(0, dosPuntos);
    let valor = dosPuntos === -1 ? '' : linea.slice(dosPuntos + 1);
    if (valor.startsWith(' ')) valor = valor.slice(1);

    switch (campo) {
      case 'event': this.evento = valor; break;
      case 'data': this.datos.push(valor); break;
      case 'id': if (!valor.includes('\0')) this.id = valor; break;
      default: break; // "retry" y campos desconocidos se ignoran
    }
    return null;
  }

  private despachar(): MensajeSse | null {
    if (this.datos.length === 0) {
      this.evento = '';
      return null;
    }
    const msg: MensajeSse = { evento: this.evento || 'message', datos: this.datos.join('\n'), id: this.id };
    this.evento = '';
    this.datos = [];
    return msg;
  }
}
