package com.mayezer.streaminghistory.portability;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.portability.PortableDataTest.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DataPreviewsTest {
    @Test void expiredPreviewIsRemovedAndCannotBeConfirmed() {
        var session = new MockHttpSession(); byte[] raw = bytes(empty()); UUID token = UUID.randomUUID();
        session.setAttribute(DataPreviews.KEY, new DataPreviews.Preview(raw, PortableData.sha256(raw), Instant.EPOCH, token));
        assertThat(DataPreviews.current(session)).isNull();
        assertThatThrownBy(() -> DataPreviews.restore(session, token.toString(), true, false, mock(DataService.class)))
                .isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.status()).isEqualTo(409));
    }
    @Test void oversizedReplacementInvalidatesPreviousPreviewBeforeReadingTheFile() {
        var session = new MockHttpSession(); byte[] raw = bytes(empty());
        DataPreviews.validate(new MockMultipartFile("file", raw), session);
        var large = new MockMultipartFile("file", raw) { @Override public long getSize() { return PortableData.MAX_BYTES + 1L; } };
        assertThatThrownBy(() -> DataPreviews.validate(large, session)).isInstanceOf(HistoryProblem.class);
        assertThat(DataPreviews.current(session)).isNull();
    }
    @Test void validationCannotReplaceBytesDuringConfirmationAndNewPreviewSurvivesThatConfirmation() throws Exception {
        var session = new MockHttpSession(); byte[] raw = bytes(empty());
        var file = new MockMultipartFile("file", raw); var original = DataPreviews.validate(file, session);
        var data = mock(DataService.class); var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        doAnswer(c -> {entered.countDown(); assertThat(release.await(5, TimeUnit.SECONDS)).isTrue(); return null;}).when(data).restore(raw);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var confirmation = executor.submit(() -> DataPreviews.restore(session, original.token().toString(), true, false, data));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            var validation = executor.submit(() -> DataPreviews.validate(file, session));
            try {assertThatThrownBy(() -> validation.get(100, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);}
            finally {release.countDown();}
            confirmation.get(5, TimeUnit.SECONDS); var current = validation.get(5, TimeUnit.SECONDS);
            assertThat(current.token()).isNotEqualTo(original.token());
            assertThat(DataPreviews.current(session).token()).isEqualTo(current.token()); verify(data).restore(raw);
        }
    }
}
