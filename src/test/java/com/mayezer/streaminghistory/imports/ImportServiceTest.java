package com.mayezer.streaminghistory.imports;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.imports.NetflixCsvParserTest.csv;
import static org.assertj.core.api.Assertions.*;

class ImportServiceTest {
    final Store store = new Store();
    final ImportService service = new ImportService(new NetflixCsvParser(), store);
    final MockMultipartFile file = new MockMultipartFile("file", "../../ignored.exe", "application/octet-stream", csv("Title,Date\nA,1/2/26"));

    static class Store extends ImportRepository {
        int writes;
        String hash;
        Store() { super(null); }
        @Override public UUID save(String scope, boolean confirmed, String hash, List<ImportData.Item> items) {
            writes++; this.hash = hash; return UUID.randomUUID();
        }
    }
    @Test void validatesContentIndependentlyOfFilenameAndContentTypeAndHashesOriginalBytes() {
        service.upload("NETFLIX", NetflixCsvParser.FORMAT, "meu-perfil", true, file);
        assertThat(store.writes).isOne();
        assertThat(store.hash).isEqualTo("32b88ca6cfc950efbbde849818b2d5ed9a68aa0e55676bf9a45c698759af027a");
    }
    @ParameterizedTest @NullAndEmptySource @ValueSource(strings = {"a@b.com", "../perfil", "com espaço", " perfil", "á"})
    void refusesInvalidScopeBeforePersistence(String scope) {
        assertThatThrownBy(() -> service.upload("NETFLIX", NetflixCsvParser.FORMAT, scope, true, file)).isInstanceOf(HistoryProblem.class);
        assertThat(store.writes).isZero();
    }
    @Test void refusesLongScopeUnsupportedSourceAndFormat() {
        assertThatThrownBy(() -> service.upload("NETFLIX", NetflixCsvParser.FORMAT, "a".repeat(101), true, file)).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> service.upload("OTHER", NetflixCsvParser.FORMAT, "a", true, file))
                .isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.status()).isEqualTo(415));
        assertThatThrownBy(() -> service.upload("NETFLIX", "v2", "a", true, file)).isInstanceOf(HistoryProblem.class);
        assertThat(store.writes).isZero();
    }
    @Test void malformedCsvAndReadFailureNeverReachPersistence() {
        assertThatThrownBy(() -> service.upload("NETFLIX", NetflixCsvParser.FORMAT, "a", true,
                new MockMultipartFile("file", csv("Title,Date\nA,1/1/26\n\"bad")))).isInstanceOf(HistoryProblem.class);
        var unreadable = new MockMultipartFile("file", new byte[0]) {
            @Override public InputStream getInputStream() throws IOException { throw new IOException("private filename"); }
        };
        assertThatThrownBy(() -> service.upload("NETFLIX", NetflixCsvParser.FORMAT, "a", true, unreadable))
                .isInstanceOf(HistoryProblem.class).hasMessageNotContaining("private filename");
        assertThat(store.writes).isZero();
    }
    @Test void boundsReadEvenWhenDeclaredFileSizeIsFalse() {
        var oversized = new MockMultipartFile("file", new byte[NetflixCsvParser.MAX_BYTES + 1]) {
            @Override public long getSize() { return 1; }
        };
        assertThatThrownBy(() -> service.upload("NETFLIX", NetflixCsvParser.FORMAT, "a", true, oversized))
                .isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.status()).isEqualTo(413));
        assertThat(store.writes).isZero();
    }
}
