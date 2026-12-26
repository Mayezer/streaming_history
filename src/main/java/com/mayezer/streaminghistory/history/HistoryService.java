package com.mayezer.streaminghistory.history;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.ratings.PersonalRating;

import static com.mayezer.streaminghistory.history.HistoryData.*;

@Service
@Transactional
public class HistoryService {
    private final HistoryRepository repository;

    public HistoryService(HistoryRepository repository) { this.repository = repository; }

    public UUID createMovie(String title, Integer year) {
        Movie movie = validatedMovie(UUID.randomUUID(), title, year);
        repository.insertMovie(movie);
        return movie.id();
    }

    /** The form's UUID is also the new movie identity; it never merges movies by title. */
    public UUID createMovie(UUID commandId, String title, Integer year) {
        if (commandId == null) invalid("Formulário sem identificador. Abra um novo cadastro.");
        Movie requested = validatedMovie(commandId, title, year);
        if (!repository.insertMovieIfAbsent(requested)) {
            // Read the original personal fields, not the catalog's display fallback.
            Movie existing = repository.movie(commandId, true).orElseThrow();
            if (!requested.equals(existing)) throw new HistoryProblem(409,
                    "Este cadastro já foi usado com outros dados. Abra um novo formulário.");
        }
        return commandId;
    }

    private static Movie validatedMovie(UUID id, String title, Integer year) {
        title = optionalText(title);
        if (title == null || title.length() > 300) invalid("Título: informe de 1 a 300 caracteres.");
        if (year != null && (year < 1 || year > 9999)) invalid("Ano: informe um valor entre 1 e 9999 ou deixe vazio.");
        return new Movie(id, title, year);
    }

    @Transactional(readOnly = true)
    public Movie movie(UUID id) {
        return repository.movie(id, false).orElseThrow(() -> new HistoryProblem(404, "Filme não encontrado."));
    }

    private void lockMovie(UUID id) {
        if (repository.movie(id, true).isEmpty()) throw new HistoryProblem(404, "Filme não encontrado.");
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Movie> search(String title, Integer year, int page) {
        validatePage(page);
        if (title != null && title.length() > 300) throw new HistoryProblem(400, "Título de busca muito longo.");
        if (year != null && (year < 1 || year > 9999)) throw new HistoryProblem(400, "Ano de busca inválido.");
        return repository.search(title == null ? "" : title.strip(), year, page);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Summary> history(Filter filter) {
        validatePage(filter.pageNumber());
        for (String id : new String[]{filter.genre(), filter.director()}) {
            if (id != null && !id.isBlank() && !id.strip().matches("Q[1-9][0-9]{0,14}")) {
                throw new HistoryProblem(400, "Gênero e direção: use o identificador Wikidata exibido nos metadados do filme.");
            }
        }
        Integer minRating = filterScore(filter.minRating());
        Integer maxRating = filterScore(filter.maxRating());
        if ((filter.title() != null && filter.title().length() > 300)
                || (filter.platform() != null && filter.platform().length() > 100)
                || (filter.from() != null && filter.to() != null && filter.from().isAfter(filter.to()))
                || (filter.minCount() != null && filter.minCount() < 0)
                || (filter.maxCount() != null && filter.maxCount() < 0)
                || (filter.minCount() != null && filter.maxCount() != null && filter.minCount() > filter.maxCount())
                || !java.util.Set.of("last", "title", "count").contains(filter.sortOrder())
                || (minRating != null && maxRating != null && minRating > maxRating)
                || (Boolean.TRUE.equals(filter.unrated()) && (minRating != null || maxRating != null))) {
            throw new HistoryProblem(400, "Filtros inválidos: confira o período, as contagens, as avaliações e a ordenação. Sem avaliação não pode ser combinado com faixa de avaliações.");
        }
        return repository.history(filter, minRating, maxRating);
    }

    private static Integer filterScore(String text) {
        if (text == null || text.isBlank()) return null;
        try { return PersonalRating.parse(text); }
        catch (HistoryProblem problem) { throw new HistoryProblem(400, problem.getMessage()); }
    }

    @Transactional(readOnly = true)
    public Summary summary(UUID movieId) { movie(movieId); return repository.summary(movieId); }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Viewing> viewings(UUID movieId, int page) {
        validatePage(page);
        movie(movieId);
        return repository.viewings(movieId, page);
    }

    @Transactional(readOnly = true)
    public Viewing viewing(UUID id) {
        return repository.viewing(id).orElseThrow(() -> new HistoryProblem(404, "Visualização não encontrada."));
    }

    public UUID add(ViewingForm form) {
        if (form.commandId() == null) invalid("Formulário sem identificador. Abra um novo registro.");
        Viewing viewing = validated(UUID.randomUUID(), form);
        lockMovie(viewing.movieId());
        var existing = repository.command(form.commandId());
        if (existing.isPresent()) return replay(existing.get(), viewing);
        confirmSameDay(viewing, Boolean.TRUE.equals(form.confirmRepeat()), null);
        if (!repository.reserveCommand(form.commandId(), viewing.id(), viewing.movieId())) {
            return replay(repository.command(form.commandId()).orElseThrow(), viewing);
        }
        repository.insert(viewing);
        return viewing.id();
    }

    private UUID replay(UUID id, Viewing requested) {
        Viewing old = repository.viewing(id).orElseThrow(() -> new HistoryProblem(409,
                "Esta visualização foi excluída. Abra um novo formulário para registrar outra sessão."));
        if (!old.movieId().equals(requested.movieId()) || !java.util.Objects.equals(old.observedDate(), requested.observedDate())
                || !java.util.Objects.equals(old.localTime(), requested.localTime())
                || !java.util.Objects.equals(old.utcOffsetMinutes(), requested.utcOffsetMinutes())
                || !java.util.Objects.equals(old.zoneId(), requested.zoneId())
                || old.timePrecision() != requested.timePrecision()
                || !java.util.Objects.equals(old.platform() == null ? null : old.platform().toLowerCase(java.util.Locale.ROOT),
                        requested.platform() == null ? null : requested.platform().toLowerCase(java.util.Locale.ROOT))
                || old.completion() != requested.completion()) {
            throw new HistoryProblem(409, "Este formulário já foi usado com outros dados. Abra um novo registro.");
        }
        return old.id();
    }

    public UUID edit(UUID id, ViewingForm form) {
        Viewing current = viewing(id);
        if (!current.movieId().equals(form.movieId())) invalid("O filme desta visualização não pode ser alterado neste formulário.");
        requireVersion(form.version());
        if (current.version() != form.version()) conflict();
        Viewing edited = validated(id, form);
        lockMovie(current.movieId());
        confirmSameDay(edited, Boolean.TRUE.equals(form.confirmRepeat()), id);
        if (repository.update(edited) != 1) conflict();
        return current.movieId();
    }

    public UUID delete(UUID id, Long version, boolean confirmed) {
        requireVersion(version);
        if (!confirmed) invalid("Confirme a exclusão desta visualização.");
        Viewing current = viewing(id);
        if (repository.delete(id, version) != 1) conflict();
        return current.movieId();
    }

    private void confirmSameDay(Viewing viewing, boolean confirmed, UUID except) {
        if (!confirmed && repository.sameDay(viewing.movieId(), viewing.observedDate(), except)) {
            invalid("Data: já existe uma visualização neste dia. Confirme que esta é uma sessão distinta.");
        }
    }

    static Viewing validated(UUID id, ViewingForm form) {
        if (form.movieId() == null) invalid("Filme: escolha uma obra local.");
        if (form.timePrecision() == null) invalid("Precisão: escolha a informação temporal conhecida.");
        if (form.timePrecision() == Precision.UNKNOWN) {
            if (form.observedDate() != null || form.localTime() != null || form.utcOffsetMinutes() != null
                    || optionalText(form.zoneId()) != null) invalid("Data desconhecida: deixe data, hora, deslocamento e fuso vazios.");
        } else if (form.observedDate() == null || form.observedDate().getYear() < 1 || form.observedDate().getYear() > 9999) {
            invalid("Data: informe uma data válida entre os anos 1 e 9999.");
        }
        if (form.completion() == null) invalid("Conclusão: selecione uma opção; use desconhecida quando não souber.");
        String platform = optionalText(form.platform());
        String zone = optionalText(form.zoneId());
        if (platform != null && platform.length() > 100) invalid("Plataforma: use no máximo 100 caracteres.");
        if (zone != null && zone.length() > 100) invalid("Fuso: use no máximo 100 caracteres.");
        Instant instant = null;
        try {
            if (form.timePrecision() == Precision.DATE || form.timePrecision() == Precision.UNKNOWN) {
                if (form.localTime() != null || form.utcOffsetMinutes() != null || zone != null) {
                    invalid("Precisão: somente data não aceita hora, deslocamento UTC ou fuso.");
                }
            } else {
                if (form.localTime() == null) invalid("Hora: informe a hora conhecida.");
                if (form.localTime().getNano() != 0) invalid("Hora: informe no máximo segundos inteiros.");
                LocalDateTime local = form.observedDate().atTime(form.localTime());
                ZoneId zoneId = zone == null ? null : ZoneId.of(zone);
                if (form.timePrecision() == Precision.LOCAL_TIME) {
                    if (form.utcOffsetMinutes() != null) invalid("Precisão: com deslocamento UTC, selecione data, hora e deslocamento.");
                } else {
                    if (form.utcOffsetMinutes() == null) invalid("Deslocamento UTC: informe o valor em minutos.");
                    ZoneOffset offset = ZoneOffset.ofTotalSeconds(Math.multiplyExact(form.utcOffsetMinutes(), 60));
                    if (zoneId != null && !zoneId.getRules().getValidOffsets(local).contains(offset)) {
                        invalid("Fuso: o deslocamento informado não é válido para esta data e hora.");
                    }
                    instant = local.toInstant(offset);
                }
            }
        } catch (DateTimeException | ArithmeticException ex) {
            invalid("Hora/fuso: confira o fuso e o deslocamento UTC (entre -1080 e 1080 minutos).");
        }
        return new Viewing(id, form.movieId(), form.commandId(), form.observedDate(), form.localTime(),
                form.utcOffsetMinutes(), zone, instant, form.timePrecision(), platform, form.completion(),
                "MANUAL", form.version() == null ? 0 : form.version());
    }

    public static String optionalText(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static void validatePage(int page) {
        if (page < 0) throw new HistoryProblem(400, "Página inválida.");
    }
    private static void requireVersion(Long version) {
        if (version == null || version < 0) invalid("Versão: recarregue a visualização antes de alterar.");
    }
    private static void invalid(String message) { throw new HistoryProblem(422, message); }
    private static void conflict() { throw new HistoryProblem(409, "A visualização foi alterada. Recarregue antes de tentar novamente."); }
}
