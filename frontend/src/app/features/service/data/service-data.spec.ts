import { DatabaseConnection } from '@core/models';
import { aDeployment, aProject, aService } from '../../../../testing/fixtures';
import { connectionDetails } from './connection-details';
import { CHART_HEIGHT, lineChart } from './line-chart';
import { statusAdvice } from './status-advice';
import { variableReferences } from './variable-references';

describe('connectionDetails', () => {
  const connection = {
    dbType: 'POSTGRESQL', host: 'db', port: '5432', password: 'p@ss', url: 'postgresql://app:p%40ss@db:5432/app'
  } as DatabaseConnection;

  it('hides the password everywhere, also where a URL writes it encoded', () => {
    const shown = connectionDetails(connection).map(detail => detail.masked).join('\n');
    expect(shown).not.toContain('p@ss');
    expect(shown).not.toContain('p%40ss');
  });

  it('leaves out what the engine does not have', () => {
    expect(connectionDetails(connection).map(detail => detail.label)).not.toContain('Username');
  });
});

describe('lineChart', () => {
  it('draws nothing without readings', () => expect(lineChart([], 100).line).toBe(''));

  it('draws a line from a single reading', () => {
    expect(lineChart([{ t: 60_000, value: 5 }], 100).line.split(' ')).toHaveLength(2);
  });

  it('grows with a reading above the scale instead of leaving the box', () => {
    const { line } = lineChart([{ t: 0, value: 10 }, { t: 1, value: 500 }], 100);
    const heights = line.split(' ').map(point => Number(point.split(',')[1]));
    expect(Math.min(...heights)).toBeGreaterThanOrEqual(0);
    expect(Math.max(...heights)).toBeLessThanOrEqual(CHART_HEIGHT);
  });
});

describe('statusAdvice', () => {
  it('has nothing to say about a running service', () => {
    expect(statusAdvice(aService(), undefined, true)).toBeNull();
  });

  it('gives the reason of a failed deploy', () => {
    const advice = statusAdvice(aService({ status: 'FAILED' }),
      aDeployment({ status: 'FAILED', errorMessage: 'The image does not exist.' }), true);
    expect(advice?.body).toBe('The image does not exist.');
  });

  it('asks for GitHub when a build cannot start without it', () => {
    const service = aService({
      sourceType: 'GITHUB', status: 'BUILDING', sourceDetails: { repositoryUrl: 'x', branch: 'main', autoDeploy: true }
    } as Partial<ReturnType<typeof aService>>);
    expect(statusAdvice(service, undefined, false)?.connectGitHub).toBe(true);
  });
});

describe('variableReferences', () => {
  it('offers the project’s variables and those of the other services', () => {
    const variable = { key: 'URL', value: 'secret-value', isSecret: true };
    const project = aProject({
      sharedVariables: [{ id: 'v', key: 'MODE', value: 'x', isSecret: false, serviceIds: [], updatedAt: '' }],
      services: [aService({ envVars: [variable] }), aService({ id: 's2', name: 'db', envVars: [variable] })]
    });
    const references = variableReferences(project, 's1');
    expect(references.map(reference => reference.template)).toEqual(['${{Project.MODE}}', '${{db.URL}}']);
    expect(JSON.stringify(references)).not.toContain('secret-value');
  });
});
