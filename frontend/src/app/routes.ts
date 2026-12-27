import { Component } from '@angular/core';
import { Routes, RouterLink } from '@angular/router';
import { DashboardComponent } from './dashboard.component';

@Component({
  selector: 'app-not-found',
  imports: [RouterLink],
  template: `<div class="empty-state"><h1>Página não encontrada</h1><p>Confira o endereço ou volte ao início para escolher uma tela.</p><a class="button primary" routerLink="/">Voltar ao início</a><a href="/">Abrir interface clássica</a></div>`,
})
class NotFoundComponent {}

export const routes: Routes = [
  { path: '', component: DashboardComponent, title: 'Início — Streaming History', pathMatch: 'full' },
  { path: 'history', loadComponent: () => import('./history.component').then(m => m.HistoryComponent), title: 'Meu histórico — Streaming History' },
  { path: 'statistics', loadComponent: () => import('./statistics.component').then(m => m.StatisticsComponent), title: 'Estatísticas — Streaming History' },
  { path: 'imports', loadComponent: () => import('./imports.component').then(m => m.ImportsComponent), data: { mode: 'index' }, title: 'Importações — Streaming History' },
  { path: 'imports/:batch/items/:id', loadComponent: () => import('./imports.component').then(m => m.ImportsComponent), data: { mode: 'review' }, title: 'Revisar importação — Streaming History' },
  { path: 'imports/:batch', loadComponent: () => import('./imports.component').then(m => m.ImportsComponent), data: { mode: 'report' }, title: 'Relatório de importação — Streaming History' },
  { path: 'recommendations', loadComponent: () => import('./recommendations.component').then(m => m.RecommendationsComponent), title: 'Descobrir filmes — Streaming History' },
  { path: 'recommendations/rewatch', loadComponent: () => import('./recommendations.component').then(m => m.RecommendationsComponent), data: { rewatch: true }, title: 'Rever filmes — Streaming History' },
  { path: 'recommendations/model', loadComponent: () => import('./controls.component').then(m => m.ControlsComponent), data: { mode: 'model' }, title: 'Modelo de recomendações — Streaming History' },
  { path: 'recommendations/training', loadComponent: () => import('./controls.component').then(m => m.ControlsComponent), data: { mode: 'training' }, title: 'Dados para treino — Streaming History' },
  { path: 'recommendations/comparison', loadComponent: () => import('./controls.component').then(m => m.ControlsComponent), data: { mode: 'comparison' }, title: 'Comparação de recomendações — Streaming History' },
  { path: 'data', loadComponent: () => import('./data.component').then(m => m.DataComponent), title: 'Controle de dados — Streaming History' },
  { path: 'data/restore', loadComponent: () => import('./data.component').then(m => m.DataComponent), data: { restore: true }, title: 'Prévia da restauração — Streaming History' },
  { path: 'recommendations/feedback', loadComponent: () => import('./assessment.component').then(m => m.AssessmentComponent), data: { mode: 'feedback' }, title: 'Filmes sem interesse — Streaming History' },
  { path: 'recommendations/:id/rating', loadComponent: () => import('./assessment.component').then(m => m.AssessmentComponent), data: { mode: 'rating' }, title: 'Avaliar filme — Streaming History' },
  { path: 'recommendations/:id/preferences', loadComponent: () => import('./assessment.component').then(m => m.AssessmentComponent), data: { mode: 'preferences' }, title: 'Interesse e desinteresse — Streaming History' },
  { path: 'catalog/update', loadComponent: () => import('./catalog.component').then(m => m.CatalogComponent), data: { mode: 'pool' }, title: 'Atualizar catálogo de descoberta — Streaming History' },
  { path: 'catalog/search', loadComponent: () => import('./catalog.component').then(m => m.CatalogComponent), data: { mode: 'search' }, title: 'Catálogo Wikidata — Streaming History' },
  { path: 'catalog/:id', loadComponent: () => import('./catalog.component').then(m => m.CatalogComponent), data: { mode: 'detail' }, title: 'Identidade e metadados — Streaming History' },
  { path: 'recommendations/:id/availability', loadComponent: () => import('./catalog.component').then(m => m.CatalogComponent), data: { mode: 'availability' }, title: 'Onde assistir no Brasil — Streaming History' },
  { path: 'movies/:id/catalog', loadComponent: () => import('./catalog.component').then(m => m.CatalogComponent), data: { mode: 'movie' }, title: 'Metadados do filme — Streaming History' },
  { path: 'movies/search', loadComponent: () => import('./local-movies.component').then(m => m.LocalMoviesComponent), title: 'Filmes locais — Streaming History' },
  { path: 'movies/new', loadComponent: () => import('./movie-form.component').then(m => m.MovieFormComponent), data: { mode: 'movie' }, title: 'Cadastrar filme — Streaming History' },
  { path: 'movies/:id/rating', loadComponent: () => import('./assessment.component').then(m => m.AssessmentComponent), data: { mode: 'local' }, title: 'Minha avaliação — Streaming History' },
  { path: 'movies/:id', loadComponent: () => import('./movie.component').then(m => m.MovieComponent), title: 'Detalhe do filme — Streaming History' },
  { path: 'viewings/new', loadComponent: () => import('./movie-form.component').then(m => m.MovieFormComponent), data: { mode: 'add' }, title: 'Registrar visualização — Streaming History' },
  { path: 'viewings/:id/edit', loadComponent: () => import('./movie-form.component').then(m => m.MovieFormComponent), data: { mode: 'edit' }, title: 'Editar visualização — Streaming History' },
  { path: 'viewings/:id/delete', loadComponent: () => import('./movie-form.component').then(m => m.MovieFormComponent), data: { mode: 'delete' }, title: 'Excluir visualização — Streaming History' },
  { path: '**', component: NotFoundComponent, title: 'Página não encontrada — Streaming History' },
];
