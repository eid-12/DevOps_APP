import { guessContainerPort, parseDockerImageRef } from './docker-image';

describe('parseDockerImageRef', () => {
  it.each([
    ['nginx', 'nginx', 'latest'],
    ['nginx:alpine', 'nginx', 'alpine'],
    [' ghcr.io/me/app:v1 ', 'ghcr.io/me/app', 'v1'],
    ['localhost:5000/app', 'localhost:5000/app', 'latest'],
    ['localhost:5000/app:v1', 'localhost:5000/app', 'v1'],
    ['nginx:', 'nginx', 'latest']
  ])('reads %j', (text, imageName, imageTag) => {
    expect(parseDockerImageRef(text)).toEqual({ imageName, imageTag });
  });
});

describe('guessContainerPort', () => {
  it('knows common images and otherwise takes 8080', () => {
    expect(guessContainerPort('library/Postgres')).toBe(5432);
    expect(guessContainerPort('me/app')).toBe(8080);
  });
});
