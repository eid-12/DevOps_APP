import { GitHubSourceDetails } from '@core/models';
import { aProject, aService } from '../../../../testing/fixtures';
import { branchOf, previewsOf } from './previews';
import { statusAdvice } from './status-advice';

const live = aService({ id: 'live', sourceType: 'GITHUB', sourceDetails: { branch: 'main' } as GitHubSourceDetails });
const preview = aService({
  id: 'next', previewOf: 'live', status: 'PENDING', sourceType: 'GITHUB', sourceDetails: { branch: 'feature/x' } as GitHubSourceDetails
});

describe('previews', () => {
  it('belong to the service they were made from', () => {
    const project = aProject({ services: [live, preview, aService({ id: 'other' })] });
    expect(previewsOf(live, project)).toEqual([preview]);
    expect(previewsOf(preview, project)).toEqual([]);
    expect(branchOf(preview)).toBe('feature/x');
  });

  it('offer no deploy button before GitHub has built the branch', () => {
    expect(statusAdvice(preview, undefined, true)?.deployLabel).toBeUndefined();
    expect(statusAdvice({ ...live, status: 'PENDING' }, undefined, true)?.deployLabel).toBe('Deploy now');
  });
});
