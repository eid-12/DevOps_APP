import { Component } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterLink } from '@angular/router';
import { PressableDirective } from '../shared/directives/pressable.directive';

@Component({
  selector: 'app-help-page',
  standalone: true,
  imports: [CommonModule, RouterLink, PressableDirective],
  template: `
<div class="page">
  <div class="container account-wrap">
    <header class="page-top">
      <div>
        <h1 class="page-title">Help & Docs</h1>
        <p class="page-sub">Quick guide for hosting on CloudBase</p>
      </div>
      <a routerLink="/dashboard" class="btn btn-ghost btn-sm" appPressable>Projects</a>
    </header>

    <ol class="guide panel">
      @for (s of sections; track s.title; let n = $index) {
        <li class="guide-step">
          <span class="guide-number" aria-hidden="true">{{ n + 1 }}</span>
          <div>
            <h2>{{ s.title }}</h2>
            <p>{{ s.body }}</p>
          </div>
          <a class="btn btn-ghost btn-sm" appPressable [routerLink]="s.link">{{ s.cta }}</a>
        </li>
      }
    </ol>
  </div>
</div>
  `
})
export class HelpPageComponent {
  readonly sections: ReadonlyArray<{ title: string; body: string; link: string; cta: string }> = [
    {
      title: 'Get Deploy access',
      body: 'New accounts can sign in and look around, but creating and deploying services stays locked until an admin enables Deploy for your account. The Projects page shows a notice while it is locked.',
      link: '/dashboard',
      cta: 'Open projects'
    },
    {
      title: 'Create a project',
      body: 'A project groups an app with its databases. Press New project, then choose a GitHub repository, a Docker image, a database, or an empty project.',
      link: '/dashboard',
      cta: 'Open projects'
    },
    {
      title: 'Connect GitHub',
      body: 'Link GitHub in Account, then pick a repository you can push to. CloudBase adds a Dockerfile if there is none, a build workflow and a webhook, so every push deploys.',
      link: '/account',
      cta: 'Connect GitHub'
    },
    {
      title: 'Deploy a service',
      body: 'Open the service and press Deploy. The Deployments tab shows each step; Logs shows what your app prints, and Terminal opens once it is running.',
      link: '/dashboard',
      cta: 'Open projects'
    },
    {
      title: 'Domains & networking',
      body: 'Each app service gets a random cloudbase*.cloudbase.website URL. Attach your own domain on the service Network tab.',
      link: '/dashboard',
      cta: 'Open projects'
    },
    {
      title: 'Databases',
      body: 'Add a Database service, then copy the private connection URL from the service Overview (no public URL).',
      link: '/dashboard',
      cta: 'Open projects'
    },
    {
      title: 'Plan & usage',
      body: 'Your plan has a shared limit for memory, CPU and storage. Projects, services and deploys are not counted against it.',
      link: '/billing',
      cta: 'View usage'
    }
  ];
}
