import { mergeVariables, readEnvFile } from './env-file';

describe('readEnvFile', () => {
  it('reads names and values, without comments and quotes', () => {
    const text = '# settings\nPORT=8080\r\nexport NAME = "My app" # shown\nCOLOUR=#fff\nHASH=a#b\nNOTE=yes # really\nEMPTY=\nURL=https://x.test/?a=1&b=2\n\nnot a line';
    expect(readEnvFile(text).map(({ key, value }) => [key, value])).toEqual([
      ['PORT', '8080'], ['NAME', 'My app'], ['COLOUR', ''], ['HASH', 'a#b'], ['NOTE', 'yes'], ['EMPTY', ''], ['URL', 'https://x.test/?a=1&b=2']
    ]);
  });

  it('keeps the last value of a repeated name', () => {
    expect(readEnvFile('A=1\nA=2')).toEqual([{ key: 'A', value: '2', isSecret: false }]);
  });

  it('marks what looks like a password or a key as secret', () => {
    const secret = (line: string) => readEnvFile(line)[0].isSecret;
    for (const line of ['API_KEY=x', 'JWT_SECRET=x', 'db_password=x', 'DATABASE_URL=postgresql://app:pw@db:5432/app']) {
      expect(secret(line), line).toBe(true);
    }
    for (const line of ['KEYBOARD=x', 'PORT=1', 'SITE=https://x.test:443/a']) expect(secret(line), line).toBe(false);
  });

  it('finds nothing in an ordinary name', () => expect(readEnvFile('MY_NAME')).toEqual([]));
});

describe('mergeVariables', () => {
  it('updates known names in place, adds new ones and drops empty rows', () => {
    const rows = [{ key: 'A', value: '1', isSecret: true }, { key: '', value: '', isSecret: false }, { key: 'B', value: '2', isSecret: false }];
    expect(mergeVariables(rows, readEnvFile('B=3\nC=4\nA=9'))).toEqual([
      { key: 'A', value: '9', isSecret: true }, { key: 'B', value: '3', isSecret: false }, { key: 'C', value: '4', isSecret: false }
    ]);
  });
});
