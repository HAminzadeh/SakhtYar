package com.sakhtyar.quality;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class Ukg01DatabaseAdminControllerTest {
    private static UsernamePasswordAuthenticationToken auth(String... roles) {
        return UsernamePasswordAuthenticationToken.authenticated("synthetic", "unused",
                AuthorityUtils.createAuthorityList(roles));
    }

    @Test void deniesBeforeDatabaseAccess() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        var controller = new Ukg01DatabaseAdminController(db);
        assertEquals(403, assertThrows(ResponseStatusException.class, () -> controller.inspect(null)).getStatusCode().value());
        assertEquals(403, assertThrows(ResponseStatusException.class, () -> controller.inspect(auth("ROLE_TESTER", "USER_MANAGE"))).getStatusCode().value());
        assertEquals(403, assertThrows(ResponseStatusException.class, () -> controller.inspect(auth("ROLE_USER"))).getStatusCode().value());
        verifyNoInteractions(db);
        assertTrue(Ukg01DatabaseAdminController.permitted(auth("USER_MANAGE")));
    }

    @Test void failureIsRedacted() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        when(db.query(any(org.springframework.jdbc.core.PreparedStatementCreator.class),
                org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.ResultSetExtractor<Ukg01DatabaseAdminController.Observation>>any()))
                .thenThrow(new IllegalStateException("private synthetic driver detail"));
        var failure = assertThrows(ResponseStatusException.class,
                () -> new Ukg01DatabaseAdminController(db).inspect(auth("USER_MANAGE")));
        assertEquals(503, failure.getStatusCode().value());
        assertFalse(failure.getMessage().contains("private synthetic"));
    }
}
