package es.grupo18.urbanpulse.audit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import es.grupo18.urbanpulse.audit.exception.ApiException;
import es.grupo18.urbanpulse.audit.security.*;

class AuthorizationServiceTest {
    final BackendIdentityClient backend = mock(BackendIdentityClient.class);
    final AuthorizationService service = new AuthorizationService(backend);
    final AuthorizedContext context = new AuthorizedContext(1, UUID.randomUUID(), true, "v1", null);
    final DelegatedAuthentication auth = new DelegatedAuthentication("opaque-original", context);
    @Test void cannotReturnReadDataWhenBackendFailsAtFinalCheck() {
        when(backend.authorize("opaque-original", null)).thenThrow(new BackendUnavailableException());
        assertThatThrownBy(() -> service.query(auth, null, c -> "protected")).isInstanceOf(BackendUnavailableException.class);
    }
    @Test void tokenRevocationAtFinalCheckRejectsResponse() {
        when(backend.authorize("opaque-original", null)).thenThrow(new ApiException(401, "UNAUTHORIZED", "revoked"));
        assertThatThrownBy(() -> service.query(auth, null, c -> "protected")).isInstanceOf(ApiException.class);
        verify(backend).authorize("opaque-original", null);
    }
    @Test void permissionRevocationAtFinalCheckRejectsResponse() {
        when(backend.authorize("opaque-original", null)).thenReturn(new AuthorizedContext(1, context.userId(), false, "v2", null));
        assertThatThrownBy(() -> service.query(auth, null, c -> "protected")).isInstanceOf(ApiException.class);
    }
}
