import { provideHttpClient } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { GitHubOAuthService } from './github-oauth.service';

const STATE = 'cloudbase.github.oauth.state';

describe('GitHubOAuthService.readAnswer', () => {
  let github: GitHubOAuthService;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient()] });
    github = TestBed.inject(GitHubOAuthService);
    sessionStorage.setItem(STATE, 'expected');
  });

  it('hands over the code this browser asked for', () => {
    expect(github.readAnswer({ code: 'abc', state: 'expected' })).toBe('abc');
  });

  it('refuses an answer nobody here asked for', () => {
    expect(() => github.readAnswer({ code: 'abc', state: 'other' })).toThrow(/does not belong/);
    sessionStorage.clear();
    expect(() => github.readAnswer({ code: 'abc' })).toThrow(/does not belong/);
  });

  it('accepts an answer only once', () => {
    github.readAnswer({ code: 'abc', state: 'expected' });
    expect(() => github.readAnswer({ code: 'abc', state: 'expected' })).toThrow();
  });

  it('says why GitHub refused', () => {
    expect(() => github.readAnswer({ error: 'access denied', state: 'expected' })).toThrow('access denied');
  });
});
