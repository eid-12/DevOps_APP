import { parseDockerImageRef } from '@shared/docker-image';
import { slugify } from '@shared/slug';

export type SourceKind = 'github' | 'docker' | 'database';
export type PromptKind = 'github' | 'docker' | 'name';

const GITHUB_URL = /github\.com\/|^https?:\/\//i;
const IMAGE_WITH_TAG = /^[a-z0-9._/-]+:[a-z0-9._-]+$/i;
const IMAGE_WITH_PATH = /^[a-z0-9._-]+(\/[a-z0-9._-]+)+$/i;

/** What the text typed into the "new" field most likely is. */
export function promptKind(text: string): PromptKind | null {
  const prompt = text.trim();
  if (!prompt) return null;
  if (GITHUB_URL.test(prompt)) return 'github';
  if (IMAGE_WITH_TAG.test(prompt) || IMAGE_WITH_PATH.test(prompt)) return 'docker';
  return 'name';
}

/** A service name suggested by the text: the repository's, the image's, or the text itself. */
export function suggestedName(text: string): string {
  const prompt = text.trim().replace(/\/+$/, '').replace(/\.git$/, '');
  const path = promptKind(prompt) === 'docker' ? parseDockerImageRef(prompt).imageName : prompt;
  return slugify(promptKind(prompt) === 'name' ? prompt : path.split('/').pop() ?? '');
}
