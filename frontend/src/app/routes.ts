import { Component } from '@angular/core';
import { Routes, RouterLink } from '@angular/router';
import { DashboardComponent } from './dashboard.component';
import { HistoryComponent } from './history.component';
import { StatisticsComponent } from './statistics.component';
import { RecommendationsComponent } from './recommendations.component';
import { MovieComponent } from './movie.component';
import { MovieFormComponent } from './movie-form.component';
import { CatalogComponent } from './catalog.component';
import { AssessmentComponent } from './assessment.component';
import { ImportsComponent } from './imports.component';

@Component({
  selector: 'app-not-found',
  imports: [RouterLink],
  template: `<div class="empty-state"><h1>Página não encontrada</h1><p>Este caminho ainda não está disponível na nova interface.</p><a class="button primary" routerLink="/">Voltar ao início</a><a href="/">Abrir interface clássica</a></div>`,
})
class NotFoundComponent {}

export const routes: Routes = [
  { path: '', component: DashboardComponent, title: 'Início — Streaming History', pathMatch: 'full' },
  { path: 'history', component: HistoryComponent, title: 'Meu histórico — Streaming History' },
  { path: 'statistics', component: StatisticsComponent, title: 'Estatísticas — Streaming History' },
  { path: 'imports', component: ImportsComponent, data: { mode: 'index' }, title: 'Importações — Streaming History' },
  { path: 'imports/:batch/items/:id', component: ImportsComponent, data: { mode: 'review' }, title: 'Revisar importação — Streaming History' },
  { path: 'imports/:batch', component: ImportsComponent, data: { mode: 'report' }, title: 'Relatório de importação — Streaming History' },
  { path: 'recommendations', component: RecommendationsComponent, title: 'Descobrir filmes — Streaming History' },
  { path: 'recommendations/rewatch', component: RecommendationsComponent, data: { rewatch: true }, title: 'Rever filmes — Streaming History' },
  { path: 'recommendations/feedback', component: AssessmentComponent, data: { mode: 'feedback' }, title: 'Filmes sem interesse — Streaming History' },
  { path: 'recommendations/:id/rating', component: AssessmentComponent, data: { mode: 'rating' }, title: 'Avaliar filme — Streaming History' },
  { path: 'recommendations/:id/preferences', component: AssessmentComponent, data: { mode: 'preferences' }, title: 'Interesse e desinteresse — Streaming History' },
  { path: 'catalog/update', component: CatalogComponent, data: { mode: 'pool' }, title: 'Atualizar catálogo de descoberta — Streaming History' },
  { path: 'catalog/search', component: CatalogComponent, data: { mode: 'search' }, title: 'Catálogo Wikidata — Streaming History' },
  { path: 'catalog/:id', component: CatalogComponent, data: { mode: 'detail' }, title: 'Identidade e metadados — Streaming History' },
  { path: 'recommendations/:id/availability', component: CatalogComponent, data: { mode: 'availability' }, title: 'Onde assistir no Brasil — Streaming History' },
  { path: 'movies/:id/catalog', component: CatalogComponent, data: { mode: 'movie' }, title: 'Metadados do filme — Streaming History' },
  { path: 'movies/new', component: MovieFormComponent, data: { mode: 'movie' }, title: 'Cadastrar filme — Streaming History' },
  { path: 'movies/:id/rating', component: AssessmentComponent, data: { mode: 'local' }, title: 'Minha avaliação — Streaming History' },
  { path: 'movies/:id', component: MovieComponent, title: 'Detalhe do filme — Streaming History' },
  { path: 'viewings/new', component: MovieFormComponent, data: { mode: 'add' }, title: 'Registrar visualização — Streaming History' },
  { path: 'viewings/:id/edit', component: MovieFormComponent, data: { mode: 'edit' }, title: 'Editar visualização — Streaming History' },
  { path: 'viewings/:id/delete', component: MovieFormComponent, data: { mode: 'delete' }, title: 'Excluir visualização — Streaming History' },
  { path: '**', component: NotFoundComponent, title: 'Página não encontrada — Streaming History' },
];
