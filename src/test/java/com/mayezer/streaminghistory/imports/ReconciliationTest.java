package com.mayezer.streaminghistory.imports;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static com.mayezer.streaminghistory.imports.ImportData.*;
import static org.assertj.core.api.Assertions.*;

class ReconciliationTest {
    @Test void fingerprintUsesOriginalFieldsAndScopeButNeverResolutionStateOrRowOrder() {
        var original = new Item(2, "  Árvore  ", "Árvore", "1/2/26", LocalDate.of(2026, 1, 2), State.WAITING, null);
        var corrected = new Item(99, "  Árvore  ", "Outro filme", "1/2/26", LocalDate.of(2026, 2, 1), State.ADDED, "corrigido");
        assertThat(ReconciliationService.fingerprint("pessoal", original))
                .isEqualTo(ReconciliationService.fingerprint("pessoal", corrected))
                .isNotEqualTo(ReconciliationService.fingerprint("outro", original));
    }
    @Test void canonicalFieldsHaveUnambiguousBoundariesAndNormalizeUnicode() {
        var a = new Item(2, "Árvore", "", "1/2/26", null, State.WAITING, null);
        var b = new Item(2, "A\u0301RVORE", "", "1/2/26", null, State.WAITING, null);
        assertThat(ReconciliationService.fingerprint("p", a)).isEqualTo(ReconciliationService.fingerprint("p", b));
        var first = new Item(2, "A\nB", "", "C", null, State.REJECTED, "erro");
        var second = new Item(2, "A", "", "B\nC", null, State.REJECTED, "erro");
        assertThat(ReconciliationService.fingerprint("p", first)).isNotEqualTo(ReconciliationService.fingerprint("p", second));
    }
    @Test void rejectedLargeFieldsCanStillBeReviewedWithoutWriteUtfLimit() {
        var item = new Item(2, "x".repeat(70_000), "", "bad", null, State.REJECTED, "Título excede limite");
        assertThat(ReconciliationService.fingerprint("p", item)).matches("[a-f0-9]{64}");
    }
}
