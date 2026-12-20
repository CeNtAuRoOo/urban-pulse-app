package es.grupo18.urbanpulse.attachment.service;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import es.grupo18.urbanpulse.attachment.model.ContentType;
import es.grupo18.urbanpulse.shared.error.ApiException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Fallos previos a la primera escritura y conservación de la causa de error. */
class PhotoUploadTest {
    private final ObjectStorageService storage = mock(ObjectStorageService.class);
    private final TransactionTemplate write = mock(TransactionTemplate.class);
    private final PreparedPhoto photo = new PreparedPhoto("prueba.png", ContentType.IMAGE_PNG, new byte[] { 1 });

    @Test
    void failureBeforeStartingTransactionCompensatesAndKeepsPrimaryCause() {
        var failure = new CannotCreateTransactionException("synthetic transaction");
        var cleanup = new IllegalStateException("synthetic deletion");
        when(write.execute(any())).thenThrow(failure);
        doThrow(cleanup).when(storage).delete("key");
        assertThatThrownBy(this::attempt).isSameAs(failure).satisfies(e ->
                assertThat(e.getSuppressed()).containsExactly(cleanup));
        verify(storage).delete("key");
    }

    @Test
    void putWithoutAcknowledgementIsNeverDeletedOrPublished() {
        var failure = new IllegalStateException("synthetic upload");
        doThrow(failure).when(storage).upload("key", photo.bytes(), "image/png");
        assertThatThrownBy(this::attempt).isInstanceOf(ApiException.class).hasCause(failure)
                .hasMessageNotContaining("key");
        verifyNoInteractions(write);
        verify(storage, never()).delete(any());
    }

    private void attempt() {
        PhotoUpload.save(storage, "key", photo, write, () -> { throw new AssertionError(); },
                () -> { throw new AssertionError(); });
    }
}
