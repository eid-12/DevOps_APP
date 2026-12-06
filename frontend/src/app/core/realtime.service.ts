import { Injectable, NgZone, effect, inject, signal } from '@angular/core';
import { Observable, Subject } from 'rxjs';
import { AuthService } from './auth.service';

/** Service status pushed on /topic/services/{projectId}. */
export interface ServiceStatusEvent {
  serviceId: string;
  name: string;
  status: string;
}

/** Deployment progress pushed on /topic/deployments/{serviceId}. */
export interface DeploymentEvent {
  deploymentId: string;
  serviceId: string;
  projectId: string;
  status: string;
  stage?: string;
  errorMessage?: string | null;
  startedAt?: string | null;
  finishedAt?: string | null;
}

interface Topic {
  id: string;
  refs: number;
  events: Subject<unknown>;
}

/**
 * Live updates from the API over one WebSocket (STOMP 1.2, the protocol the API's broker speaks). Written here rather
 * than pulled from a package: it is small, and nothing third-party runs with the user's session token.
 *
 * Connects only while some page watches a topic, signs in with the session token (the API checks it, and checks each
 * topic against the user's own projects and services), re-subscribes after reconnecting, and closes on sign-out.
 * Pages keep their own loading as the fallback; {@link connected} tells them when they can slow it down.
 */
@Injectable({ providedIn: 'root' })
export class RealtimeService {
  private readonly auth = inject(AuthService);
  private readonly zone = inject(NgZone);

  /** True while the live connection is up and authenticated. */
  readonly connected = signal(false);

  private socket: WebSocket | null = null;
  private readonly topics = new Map<string, Topic>();
  private nextId = 0;
  private retries = 0;
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private heartbeat: ReturnType<typeof setInterval> | null = null;
  private buffer = '';
  private token = '';
  /** The server refused this session (expired or revoked): no retries until the token changes. */
  private refused = false;

  constructor() {
    effect(() => {
      const token = this.auth.token();
      if (token === this.token) return;
      this.token = token;
      this.close();
      this.refused = false;
      if (token && this.topics.size) this.open();
    });
  }

  /** Events on one topic, for as long as the subscription lasts. */
  watch<T>(destination: string): Observable<T> {
    return new Observable<T>(observer => {
      let topic = this.topics.get(destination);
      if (!topic) {
        topic = { id: 'sub-' + this.nextId++, refs: 0, events: new Subject<unknown>() };
        this.topics.set(destination, topic);
        if (this.connected()) this.send('SUBSCRIBE', { id: topic.id, destination });
      }
      topic.refs++;
      const inner = topic.events.subscribe(e => observer.next(e as T));
      if (!this.socket && this.token) this.open();
      return () => {
        inner.unsubscribe();
        const t = this.topics.get(destination);
        if (t && --t.refs <= 0) {
          this.topics.delete(destination);
          if (this.connected()) this.send('UNSUBSCRIBE', { id: t.id });
          if (!this.topics.size) this.close();
        }
      };
    });
  }

  private open() {
    if (this.socket || !this.token || this.refused || typeof WebSocket === 'undefined') return;
    const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
    // Raw WebSocket transport of the API's SockJS endpoint; same origin, so the page's CSP already allows it.
    const ws = new WebSocket(`${scheme}://${location.host}/ws/websocket`);
    this.socket = ws;
    this.buffer = '';
    this.zone.runOutsideAngular(() => {
      ws.onopen = () => this.send('CONNECT', {
        'accept-version': '1.2',
        host: location.host,
        'heart-beat': '20000,0',
        Authorization: 'Bearer ' + this.token
      });
      ws.onmessage = e => this.receive(String(e.data));
      ws.onclose = () => this.zone.run(() => this.dropped(ws));
      ws.onerror = () => ws.close();
    });
  }

  private receive(data: string) {
    this.buffer += data;
    let end: number;
    while ((end = this.buffer.indexOf('\0')) >= 0) {
      const frame = this.buffer.slice(0, end);
      this.buffer = this.buffer.slice(end + 1);
      this.zone.run(() => this.handle(frame.replace(/^[\r\n]+/, '')));
    }
  }

  private handle(frame: string) {
    if (!frame) return; // heart-beat
    const split = frame.indexOf('\n\n');
    const head = (split >= 0 ? frame.slice(0, split) : frame).split('\n');
    const body = split >= 0 ? frame.slice(split + 2) : '';
    const command = head[0].trim();
    const headers: Record<string, string> = {};
    for (const line of head.slice(1)) {
      const i = line.indexOf(':');
      if (i > 0 && !(line.slice(0, i) in headers)) headers[line.slice(0, i)] = unescapeHeader(line.slice(i + 1));
    }
    if (command === 'CONNECTED') {
      this.connected.set(true);
      this.retries = 0;
      for (const [destination, t] of this.topics) this.send('SUBSCRIBE', { id: t.id, destination });
      this.startHeartbeat();
    } else if (command === 'MESSAGE') {
      const topic = [...this.topics.values()].find(t => t.id === headers['subscription']);
      if (!topic) return;
      try {
        topic.events.next(JSON.parse(body));
      } catch {
        // not JSON: ignore
      }
    } else if (command === 'ERROR') {
      if (!this.connected()) this.refused = true; // refused at CONNECT: the session is not valid
      this.socket?.close(); // session ended or not allowed; onclose decides whether to retry
    }
  }

  private send(command: string, headers: Record<string, string>) {
    if (this.socket?.readyState !== WebSocket.OPEN) return;
    // STOMP 1.2: CONNECT headers are sent as they are; every other frame escapes them.
    const lines = Object.entries(headers).map(([k, v]) => `${k}:${command === 'CONNECT' ? v.replace(/[\r\n]/g, '') : escapeHeader(v)}`);
    this.socket.send(`${command}\n${lines.join('\n')}\n\n\0`);
  }

  private startHeartbeat() {
    this.stopHeartbeat();
    // An end-of-line is a STOMP heart-beat; it keeps proxies (Cloudflare closes idle sockets after 100 s) from
    // dropping a quiet connection.
    this.zone.runOutsideAngular(() => {
      this.heartbeat = setInterval(() => {
        if (this.socket?.readyState === WebSocket.OPEN) this.socket.send('\n');
      }, 20000);
    });
  }

  private stopHeartbeat() {
    if (this.heartbeat) clearInterval(this.heartbeat);
    this.heartbeat = null;
  }

  private dropped(ws: WebSocket) {
    if (this.socket !== ws) return;
    this.socket = null;
    this.connected.set(false);
    this.stopHeartbeat();
    if (!this.token || !this.topics.size || this.refused) return;
    const delay = Math.min(30000, 1000 * 2 ** Math.min(this.retries++, 5)) + Math.random() * 1000;
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      this.open();
    }, delay);
  }

  private close() {
    if (this.reconnectTimer) clearTimeout(this.reconnectTimer);
    this.reconnectTimer = null;
    this.stopHeartbeat();
    const ws = this.socket;
    this.socket = null;
    this.connected.set(false);
    this.retries = 0;
    if (ws) {
      ws.onclose = null;
      try {
        if (ws.readyState === WebSocket.OPEN) ws.send('DISCONNECT\n\n\0');
        ws.close();
      } catch {
        // already closed
      }
    }
  }
}

function escapeHeader(v: string): string {
  return v.replace(/\\/g, '\\\\').replace(/\r/g, '\\r').replace(/\n/g, '\\n').replace(/:/g, '\\c');
}

function unescapeHeader(v: string): string {
  return v.replace(/\\(.)/g, (_, c) => (c === 'n' ? '\n' : c === 'r' ? '\r' : c === 'c' ? ':' : c));
}
