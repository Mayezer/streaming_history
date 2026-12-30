import { Component, input } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { ControlModel } from './controls';

@Component({
  selector: 'app-model-evaluation', imports: [DatePipe, DecimalPipe, RouterLink],
  template: `
    <section class="control-section model-evaluation" aria-labelledby="evaluation-title">
      <h2 id="evaluation-title">Avaliação independente disponível</h2>
      @if (model(); as status) {
        @if (status.version) {
          <p>Artefato: <strong>{{ status.version }}</strong>. Obras no treino: {{ status.trainingCount | number:'1.0-0':'pt' }}.</p>
          <p>Ativação (UTC): {{ status.activatedAt | date:'dd/MM/yyyy HH:mm:ss':'+0000':'pt' }}.</p>
          @if (status.validation && status.test) {
            <p>Valores do experimento offline original, sem novo treino ou avaliação nesta consulta. A validação escolheu o hiperparâmetro; o teste permaneceu separado. Se os dados mudaram, as métricas continuam referentes ao experimento original.</p>
            <p class="form-help">Para consultar todas as colunas em telas pequenas, deslize a tabela ou use as setas com ela em foco.</p>
            <div class="control-table" role="region" aria-label="Métricas do experimento offline" tabindex="0"><table>
              <caption>Erro absoluto médio (MAE) no mesmo recorte de notas</caption>
              <thead><tr><th scope="col">Recorte</th><th scope="col">Obras</th><th scope="col">MAE Ridge</th><th scope="col">MAE média do treino</th></tr></thead>
              <tbody><tr><th scope="row">Validação</th><td>{{ status.validation.count }}</td><td>{{ status.validation.mae | number:'1.4-4':'pt' }}</td><td>{{ status.validation.meanMae | number:'1.4-4':'pt' }}</td></tr>
                <tr><th scope="row">Teste</th><td>{{ status.test.count }}</td><td>{{ status.test.mae | number:'1.4-4':'pt' }}</td><td>{{ status.test.meanMae | number:'1.4-4':'pt' }}</td></tr></tbody>
            </table></div>
          } @else {
            <p class="cache-warning">Este modelo automático usa todas as notas utilizáveis e não possui avaliação independente de validação/teste. Não há nova medida de qualidade. Para avaliar fora do treino, use o <a routerLink="/recommendations/training">experimento offline com recortes separados</a>.</p>
          }
        } @else { <p>Não há métricas de um artefato válido disponível. As baselines locais continuam comparáveis.</p> }
      } @else { <p>Não há métricas de um artefato válido disponível. As baselines locais continuam comparáveis.</p> }
      <p>MAE menor indica menor erro de estimativa de notas nesse recorte, sem comprovar melhor descoberta. Partições pequenas ou pouco representativas limitam os resultados.</p>
      <p>Os scores da afinidade por conteúdo, dos gêneros declarados e da seleção geral não são notas estimadas e não recebem MAE. Os candidatos inéditos não têm relevância conhecida: não há Precision@K, Recall@K ou ganho de qualidade medido aqui.</p>
    </section>`,
})
export class ModelEvaluationComponent { readonly model = input.required<ControlModel | null>(); }
