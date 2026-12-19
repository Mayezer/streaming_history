package com.mayezer.streaminghistory.imports;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.imports.ImportData.*;
import static org.assertj.core.api.Assertions.*;

class NetflixCsvParserTest {
    final NetflixCsvParser parser = new NetflixCsvParser();
    static byte[] csv(String value) { return value.getBytes(StandardCharsets.UTF_8); }

    @Test void contractFixturePreservesEveryItemAndReconcilesErrors() throws Exception {
        var items = parser.parse(getClass().getResourceAsStream("/imports/netflix-viewing-history.csv").readAllBytes());
        assertThat(items).hasSize(10);
        assertThat(items.stream().filter(i -> i.state() == State.WAITING)).hasSize(7);
        assertThat(items.stream().filter(i -> i.state() == State.REJECTED)).hasSize(3);
        assertThat(items.get(0).originalTitle()).isEqualTo(items.get(4).originalTitle());
        assertThat(items.get(0).rowNumber()).isEqualTo(2);
        assertThat(items.get(4).rowNumber()).isEqualTo(6);
        assertThat(items.get(1).originalTitle()).isEqualTo("Filme fictício, Parte II");
        assertThat(items.get(1).observedDate()).isEqualTo(LocalDate.of(2026, 1, 2));
        assertThat(items.get(2).originalTitle()).isEqualTo("Filme fictício: \"O retorno\"");
        assertThat(items.get(2).observedDate()).isEqualTo(LocalDate.of(2024, 2, 29));
        assertThat(items.get(3).state()).isEqualTo(State.WAITING);
        assertThat(items.get(5).originalTitle()).isEqualTo("   ");
        assertThat(items.get(5).reason()).contains("Título vazio");
        assertThat(items.get(6).originalTitle()).isEqualTo("  Filme fictício — Espaços  ");
        assertThat(items.get(6).searchTitle()).isEqualTo("Filme fictício — Espaços");
        assertThat(items.get(7).observedDate()).isNull();
        assertThat(items.get(8).originalDateText()).isEmpty();
        assertThat(items.get(9).observedDate()).isEqualTo(LocalDate.of(2069, 1, 1));
    }

    @ParameterizedTest @ValueSource(strings = {"", "Title,Date\n", "Date,Title\na,1/1/26", "Title,Date,Other\na,1/1/26,x",
            "Title,Date\na,1/1/26,x", "Title,Date\na", "Title,Date\n\n", "Title,Date\n\"a,1/1/26",
            "Title,Date\na\"b,1/1/26", "Title,Date\n\"a\"oops,1/1/26", "Title,Date\na,1/1/26\r",
            "\uFEFFTitle,Date\na,1/1/26", "Title,Date\na\0b,1/1/26"})
    void rejectsGlobalErrorsInsteadOfDiscardingRecords(String text) {
        assertThatThrownBy(() -> parser.parse(csv(text))).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(422));
    }

    @Test void rejectsInvalidUtf8RatherThanReplacingIt() {
        assertThatThrownBy(() -> parser.parse(new byte[]{(byte) 0xc3, (byte) 0x28}))
                .isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.getMessage()).contains("UTF-8"));
    }

    @Test void supportsCrLfQuotedLineBreaksEscapesAndFinalRecordWithoutNewline() {
        var items = parser.parse(csv("Title,Date\r\n\"A, \"\"B\"\"\r\nC\",1/2/26\r\n\"D\",12/31/99"));
        assertThat(items).hasSize(2);
        assertThat(items.getFirst().originalTitle()).isEqualTo("A, \"B\"\r\nC");
        assertThat(items.getLast().observedDate()).isEqualTo(LocalDate.of(2099, 12, 31));
        assertThat(items.getLast().rowNumber()).isEqualTo(3);
    }

    @ParameterizedTest @ValueSource(strings = {"", "2/29/25", "13/1/26", "1/32/26", "0/1/26", "1/0/26", "1/1/2026", " 1/1/26", "1/1/26 ", "01/001/26", "١/١/٢٦"})
    void invalidDatesRemainRejectedBesideValidRecords(String date) {
        var items = parser.parse(csv("Title,Date\nA," + date + "\nB,2/29/00"));
        assertThat(items).hasSize(2);
        assertThat(items.getFirst().state()).isEqualTo(State.REJECTED);
        assertThat(items.getFirst().originalDateText()).isEqualTo(date);
        assertThat(items.getLast().observedDate()).isEqualTo(LocalDate.of(2000, 2, 29));
    }

    @Test void titleLimitCountsUnicodeCharactersAndReportsBothFieldErrors() {
        var items = parser.parse(csv("Title,Date\n" + "🎬".repeat(500) + ",1/1/26\n" + "x".repeat(501) + ",bad\n\u2003,1/1/26"));
        assertThat(items.getFirst().state()).isEqualTo(State.WAITING);
        assertThat(items.get(1).originalTitle()).hasSize(501);
        assertThat(items.get(1).reason()).contains("500", "Data inválida");
        assertThat(items.getLast().state()).isEqualTo(State.REJECTED);
    }

    @Test void enforcesByteLimitAndPreservesOversizedTitleAtExactlyTheFileLimit() {
        String prefix = "Title,Date\n";
        String suffix = ",1/1/26";
        byte[] exact = csv(prefix + "x".repeat(NetflixCsvParser.MAX_BYTES - prefix.length() - suffix.length()) + suffix);
        assertThat(parser.parse(exact).getFirst().state()).isEqualTo(State.REJECTED);
        assertThatThrownBy(() -> parser.parse(new byte[NetflixCsvParser.MAX_BYTES + 1]))
                .isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.status()).isEqualTo(413));
    }

    @Test void recordLimitExcludesHeaderAndDoesNotCollapseRepeatedRecords() {
        String text = "Title,Date\n" + "A,1/1/26\n".repeat(50_000);
        var items = parser.parse(csv(text));
        assertThat(items).hasSize(50_000);
        assertThat(items.getLast().rowNumber()).isEqualTo(50_001);
        assertThatThrownBy(() -> parser.parse(csv(text + "A,1/1/26\n"))).isInstanceOf(HistoryProblem.class);
    }
}
