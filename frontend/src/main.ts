import { bootstrapApplication } from '@angular/platform-browser';
import { provideHttpClient } from '@angular/common/http';
import { provideRouter, withInMemoryScrolling } from '@angular/router';
import { AppComponent } from './app/app.component';
import { routes } from './app/routes';

const recovery = document.querySelector('form.boot-message');
bootstrapApplication(AppComponent, {
  providers: [provideHttpClient(), provideRouter(routes, withInMemoryScrolling({ scrollPositionRestoration: 'enabled' }))],
}).catch(() => {
  // Bootstrap may already have cleared the host. Keep recovery independent of Angular.
  if (recovery) document.querySelector('app-root')?.replaceChildren(recovery);
  document.title = 'Interface indisponível — Streaming History';
});
