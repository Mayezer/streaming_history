import { Component, input } from '@angular/core';
import type { Recommendations } from './recommendations';

@Component({
  selector: 'p[appReleaseYearNote]',
  template: `
    Só entram na lista filmes com lançamento original confirmado a partir de {{ pool().minimumYear }}.
    @if (pool().yearExclusions; as skipped) {
      @if (skipped.BEFORE_MIN_YEAR; as count) { {{ count }} {{ count === 1 ? 'filme anterior' : 'filmes anteriores' }} a esse ano. }
      @if (skipped.MISSING_YEAR; as count) { {{ count }} {{ count === 1 ? 'filme sem ano confirmado' : 'filmes sem ano confirmado' }}. }
      @if (skipped.CONFLICTING_METADATA; as count) { {{ count }} {{ count === 1 ? 'filme com anos diferentes' : 'filmes com anos diferentes' }} no cadastro e no catálogo. }
    }
  `,
})
export class ReleaseYearNoteComponent {
  readonly pool = input.required<Recommendations['pool']>({ alias: 'appReleaseYearNote' });
}
