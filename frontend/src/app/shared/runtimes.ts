import { ServiceRuntime } from '@core/models';

export interface RuntimeInfo {
  label: string;
  short: string;
  hint: string;
  /** Suggested command; empty where the built image already knows how to start. */
  startCommand: string;
}

export const RUNTIMES: Record<ServiceRuntime, RuntimeInfo> = {
  node: { label: 'Node.js', short: 'JS', hint: 'npm / yarn · Express, Next, Nest', startCommand: '' },
  java: { label: 'Java', short: 'JV', hint: 'Maven / Gradle · Spring Boot', startCommand: 'java -jar /app/app.jar' },
  python: {
    label: 'Python',
    short: 'PY',
    hint: 'pip · FastAPI, Django, Flask',
    startCommand: 'python -m uvicorn main:app --host 0.0.0.0 --port 8000'
  },
  go: { label: 'Go', short: 'GO', hint: 'go build · Gin, Fiber, Echo', startCommand: '/app/app' },
  dotnet: { label: '.NET', short: 'NET', hint: 'dotnet publish · ASP.NET', startCommand: 'dotnet App.dll' },
  php: { label: 'PHP', short: 'PHP', hint: 'Composer · Laravel, Symfony', startCommand: 'apache2-foreground' },
  rust: { label: 'Rust', short: 'RS', hint: 'cargo · Axum, Actix', startCommand: '/app/app' },
  other: { label: 'Other', short: '…', hint: 'Custom Dockerfile / image', startCommand: '' }
};
