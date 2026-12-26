import { ChangeDetectionStrategy, Component, ElementRef, afterNextRender, inject, viewChild } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { AuthService } from '@core/auth.service';
import { AuthFlow } from '../auth-flow';
import { AuthSubmitComponent } from './auth-submit.component';

/** The second step of signing in to an account with two-step sign-in. */
@Component({
  selector: 'app-two-factor-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AuthSubmitComponent, ReactiveFormsModule],
  template: `
    <form class="auth-form" [formGroup]="form" (ngSubmit)="submit()">
      <p class="muted auth-form-sub">
        Open your authenticator app and enter the 6-digit code for CloudBase.
        Lost your phone? Enter one of your recovery codes instead.
      </p>
      <div class="field">
        <label for="auth-2fa">Authentication code</label>
        <input #codeInput id="auth-2fa" formControlName="code" inputmode="numeric" maxlength="20" placeholder="123456" autocomplete="one-time-code" />
      </div>
      <app-auth-submit label="Verify and sign in" [disabled]="form.invalid" />
      <button type="button" class="btn btn-ghost auth-submit" [disabled]="flow.loading()" (click)="flow.go('login')">Back</button>
    </form>
  `
})
export class TwoFactorFormComponent {
  protected readonly flow = inject(AuthFlow);
  private readonly auth = inject(AuthService);
  private readonly input = viewChild.required<ElementRef<HTMLInputElement>>('codeInput');
  protected readonly form = new FormGroup({
    code: new FormControl('', { nonNullable: true, validators: Validators.required })
  });

  constructor() {
    afterNextRender(() => this.input().nativeElement.focus());
  }

  protected submit(): void {
    if (this.form.invalid) return;
    this.flow.send(
      this.auth.loginTwoFactor(this.flow.challenge(), this.form.controls.code.value.trim()),
      session => this.flow.signedIn(session),
      (text, status) => {
        this.form.reset();
        const tooLate = status === 401 && /timed out/i.test(text);
        if (tooLate) this.flow.go('login', { text, tone: 'error' });
        return tooLate;
      }
    );
  }
}
