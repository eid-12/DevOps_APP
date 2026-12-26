export interface DockerImageRef {
  imageName: string;
  imageTag: string;
}

/** Ports the well-known images listen on, matched by a part of the image name; the first match wins. */
const KNOWN_PORTS: ReadonlyArray<[part: string, port: number]> = [
  ['postgres', 5432],
  ['mysql', 3306],
  ['mariadb', 3306],
  ['redis', 6379],
  ['mongo', 27017],
  ['grafana', 3000],
  ['ghost', 2368],
  ['nginx', 80],
  ['httpd', 80],
  ['whoami', 80],
  ['hello', 80]
];
const DEFAULT_PORT = 8080;

/** Small public images to try the platform with. */
export const DOCKER_IMAGE_PRESETS = [
  { image: 'nginxdemos/hello', tag: 'latest', port: 80, label: 'Hello (demo)' },
  { image: 'nginx', tag: 'alpine', port: 80, label: 'Nginx' },
  { image: 'traefik/whoami', tag: 'latest', port: 80, label: 'Whoami' },
  { image: 'httpd', tag: 'alpine', port: 80, label: 'Apache' },
  { image: 'ghost', tag: 'alpine', port: 2368, label: 'Ghost' }
] as const;

/** Splits "registry:5000/name:tag" at the tag; a colon followed by a slash belongs to the registry's port. */
export function parseDockerImageRef(text: string): DockerImageRef {
  const ref = text.trim();
  const colon = ref.lastIndexOf(':');
  if (colon > 0 && !ref.slice(colon + 1).includes('/')) {
    return { imageName: ref.slice(0, colon), imageTag: ref.slice(colon + 1) || 'latest' };
  }
  return { imageName: ref, imageTag: 'latest' };
}

export function guessContainerPort(imageName: string): number {
  const name = imageName.toLowerCase();
  return KNOWN_PORTS.find(([part]) => name.includes(part))?.[1] ?? DEFAULT_PORT;
}
