package com.mayezer.streaminghistory.frontend;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.imports.*;
import static com.mayezer.streaminghistory.frontend.FrontendImports.*;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class FrontendImportService {
    private final ImportService imports;
    private final ReconciliationService reconciliation;
    private final HistoryService history;
    public FrontendImportService(ImportService imports, ReconciliationService reconciliation, HistoryService history) {
        this.imports = imports; this.reconciliation = reconciliation; this.history = history;
    }
    public Index index(int page, FrontendMovie.Csrf csrf) {
        var batches = imports.batches(page);
        return new Index(new Page<>(batches.items().stream().map(Batch::from).toList(), batches.number(),
                batches.total(), batches.hasNext()), imports.scopes(), NetflixCsvParser.FORMAT,
                NetflixCsvParser.MAX_BYTES, NetflixCsvParser.MAX_RECORDS, csrf);
    }
    public Report report(UUID batch, int page, FrontendMovie.Csrf csrf) {
        var report = imports.report(batch, page);
        return new Report(Batch.from(report.batch()), new Page<>(report.items().stream().map(Item::from).toList(),
                report.number(), report.batch().total(), report.hasNext()), csrf);
    }
    public Review review(UUID batch, UUID id, String title, UUID movieId, int page, int receiptPage, int eventPage,
            FrontendMovie.Csrf csrf) {
        var review = reconciliation.review(batch, id, movieId, receiptPage, eventPage);
        String query = title == null ? review.item().searchTitle().substring(0, Math.min(300, review.item().searchTitle().length())) : title;
        var movies = history.search(query, null, page);
        var selected = movieId == null ? null : history.movie(movieId);
        return new Review(batch, Item.from(review.item()), Long.toString(review.item().version()),
                Receipt.from(review.receipt()), Event.from(review.event()),
                new Page<>(review.receipts().items().stream().map(r -> new ReceiptChoice(Receipt.from(r.receipt()), Event.from(r.event()))).toList(),
                        review.receipts().number(), review.receipts().total(), review.receipts().hasNext()),
                new Page<>(review.events().items().stream().map(Event::from).toList(), review.events().number(),
                        review.events().total(), review.events().hasNext()), Page.from(movies), selected, query, actions(review), csrf);
    }
    private static List<Action> actions(ImportData.Review review) {
        var forget = new Action("FORGET", "Excluir procedência", "Exclui o recibo de todos os itens que o compartilham. Reimportações perderão o reconhecimento desta origem. Se a sessão ficar sem evidências, escolha seu destino.");
        if (review.receipt() == null) return List.of(
                new Action("NEW", "Confirmar nova sessão distinta", "Cria uma visualização Netflix na data interpretada, somente com data e conclusão desconhecida. Confirme que é uma sessão distinta mesmo diante de possíveis sobreposições."),
                new Action("LINK", "Vincular a uma visualização existente", "Acrescenta uma procedência à sessão escolhida, preservando seus dados e sem criar outra sessão. As datas devem coincidir."),
                new Action("DUPLICATE", "Confirmar a mesma origem / duplicado", "Compartilha o recibo escolhido sem criar consumo. Uma origem suprimida mantém a exclusão da visualização."),
                new Action("CORRECT", "Corrigir entrada para nova análise", "Preserva o título e a data originais e reabre a análise com os valores corrigidos. Não cria visualização."),
                new Action("IGNORE", "Ignorar explicitamente este item", "Registra o motivo sem criar consumo, inclusive para episódios ou conteúdo de tipo incerto."));
        if (review.receipt().suppressed()) return List.of(
                new Action("RECREATE", "Recriar visualização de origem suprimida", "Recria explicitamente uma sessão Netflix na obra escolhida, somente com data e conclusão desconhecida, e reativa o recibo compartilhado."), forget);
        return List.of(
                new Action("MOVE", "Corrigir o filme da sessão inteira", "Altera a obra da visualização inteira, mantendo UUID, dados temporais e todas as procedências. Não transporta avaliações entre filmes."),
                new Action("REASSIGN", "Revincular somente esta procedência", "Move este recibo e todos os itens que o compartilham para outra sessão escolhida ou uma nova sessão distinta. Outras procedências permanecem na sessão anterior; escolha seu destino caso fique sem evidências."), forget);
    }
}
