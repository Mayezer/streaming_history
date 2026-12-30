import { Component, input } from '@angular/core';
import type { Recommendations } from './recommendations';

@Component({
  selector: 'p[appReleaseYearNote]',
  template: `
    Só entram na lista filmes com lançamento original confirmado a partir de {{ pool().minimumYear }}.
    Produções e coproduções da Índia ficam de fora.
    @if (pool().countryExclusions; as countries) {
      @if (countries.EXCLUDED_PRODUCTION_COUNTRY; as count) { {{ count }} {{ count === 1 ? 'filme excluído' : 'filmes excluídos' }} por esse critério. }
      @if (countries.MISSING_COUNTRY; as count) { {{ count }} {{ count === 1 ? 'filme sem país confirmado' : 'filmes sem país confirmado' }}. }
      @if (countries.INCOMPLETE_COUNTRY; as count) { {{ count }} {{ count === 1 ? 'filme com dados de país incompletos' : 'filmes com dados de país incompletos' }}. }
      @if (countries.MISSING_COUNTRY || countries.INCOMPLETE_COUNTRY) { Atualize os dados no catálogo para conferir a origem. }
    }
    @if (pool().yearExclusions; as skipped) {
      @if (skipped.BEFORE_MIN_YEAR; as count) { {{ count }} {{ count === 1 ? 'filme anterior' : 'filmes anteriores' }} a {{ pool().minimumYear }}. }
      @if (skipped.MISSING_YEAR; as count) { {{ count }} {{ count === 1 ? 'filme sem ano confirmado' : 'filmes sem ano confirmado' }}. }
      @if (skipped.CONFLICTING_METADATA; as count) { {{ count }} {{ count === 1 ? 'filme com anos diferentes' : 'filmes com anos diferentes' }} no cadastro e no catálogo. }
    }
  `,
})
export class ReleaseYearNoteComponent {
  readonly pool = input.required<Recommendations['pool']>({ alias: 'appReleaseYearNote' });
}
