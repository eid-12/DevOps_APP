import { ChangeDetectionStrategy, Component } from '@angular/core';
import { RouterLink } from '@angular/router';

const TOPICS: ReadonlyArray<{ title: string; text: string; link: string; action: string }> = [
  {
    title: 'Get Deploy access',
    text: 'New accounts can sign in and look around, but creating and deploying services stays locked until an admin enables Deploy for your account. The Projects page shows a notice while it is locked.',
    link: '/dashboard',
    action: 'Open projects'
  },
  {
    title: 'Create a project',
    text: 'A project groups an app with its databases. Press New project, then choose a GitHub repository, a Docker image, a database, or an empty project.',
    link: '/dashboard',
    action: 'Open projects'
  },
  {
    title: 'Connect GitHub',
    text: 'Link GitHub in Account, then pick a repository you can push to. CloudBase adds a Dockerfile if there is none, a build workflow and a webhook, so every push deploys.',
    link: '/account',
    action: 'Connect GitHub'
  },
  {
    title: 'Deploy a service',
    text: 'Open the service and press Deploy. The Deployments tab shows each step; Logs shows what your app prints, and Terminal opens once it is running. An update takes over only when it answers, so your visitors do not notice it.',
    link: '/dashboard',
    action: 'Open projects'
  },
  {
    title: 'Variables & secrets',
    text: 'Set them while adding a service or on its Variables tab. Paste a whole .env file into a KEY field to add everything at once. Changes apply on the next deploy.',
    link: '/dashboard',
    action: 'Open projects'
  },
  {
    title: 'Find a problem',
    text: 'The Logs tab follows your app live. Search it, show errors only, or download the lines to send them to someone.',
    link: '/dashboard',
    action: 'Open projects'
  },
  {
    title: 'Preview a branch',
    text: 'On the Overview of a GitHub service, make a preview of another branch. It runs at its own address; Publish puts exactly that version on your live service.',
    link: '/dashboard',
    action: 'Open projects'
  },
  {
    title: 'Domains & networking',
    text: 'Each app service gets a random cloudbase*.cloudbase.website URL. Attach your own domain on the service Network tab.',
    link: '/dashboard',
    action: 'Open projects'
  },
  {
    title: 'Databases',
    text: 'Add a Database service, then copy the private connection URL from the service Overview (no public URL).',
    link: '/dashboard',
    action: 'Open projects'
  },
  {
    title: 'Backups',
    text: 'Databases and apps with a volume are backed up every day. The Backups tab of the service makes one now, restores one, or downloads it.',
    link: '/dashboard',
    action: 'Open projects'
  },
  {
    title: 'Plan & usage',
    text: 'Your plan has a shared limit for memory, CPU and storage. Projects, services and deploys are not counted against it.',
    link: '/billing',
    action: 'View usage'
  }
];

@Component({
  selector: 'app-help-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink],
  template: `
    <div class="page">
      <div class="container account-wrap">
        <header class="page-top">
          <div>
            <h1 class="page-title">Help &amp; Docs</h1>
            <p class="page-sub">Quick guide for hosting on CloudBase</p>
          </div>
          <a routerLink="/dashboard" class="btn btn-ghost btn-sm">Projects</a>
        </header>

        <ol class="guide panel">
          @for (topic of topics; track topic.title; let n = $index) {
            <li class="guide-step">
              <span class="guide-number" aria-hidden="true">{{ n + 1 }}</span>
              <div>
                <h2>{{ topic.title }}</h2>
                <p>{{ topic.text }}</p>
              </div>
              <a class="btn btn-ghost btn-sm" [routerLink]="topic.link">{{ topic.action }}</a>
            </li>
          }
        </ol>
      </div>
    </div>
  `
})
export class HelpPageComponent {
  protected readonly topics = TOPICS;
}
