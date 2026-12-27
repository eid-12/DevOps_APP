import { freeName, promptKind, suggestedName } from './source-prompt';

describe('promptKind', () => {
  it.each([
    ['https://github.com/me/shop', 'github'],
    ['github.com/me/shop', 'github'],
    ['nginx:alpine', 'docker'],
    ['ghcr.io/me/app', 'docker'],
    ['my shop', 'name'],
    ['   ', null]
  ])('reads %j as %s', (text, kind) => expect(promptKind(text)).toBe(kind));
});

describe('suggestedName', () => {
  it.each([
    ['https://github.com/me/My_Shop.git', 'my-shop'],
    ['ghcr.io/me/api:v2', 'api'],
    ['My Shop!', 'my-shop']
  ])('names %j %s', (text, name) => expect(suggestedName(text)).toBe(name));
});

describe('freeName', () => {
  it.each([
    ['postgres', [], 'postgres'],
    ['postgres', ['Postgres'], 'postgres-2'],
    ['postgres', ['postgres', 'postgres-2'], 'postgres-3'],
    ['', ['web'], '']
  ])('%j among %j is %j', (name, taken, free) => expect(freeName(name, taken)).toBe(free));
});
