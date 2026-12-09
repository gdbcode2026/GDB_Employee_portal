package com.growdigitalbridge.attendance.api;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.HttpMethod;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Locks in the error mapping found by the live test: lost races and unknown paths must not become a bare 500. */
class ApiExceptionHandlerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new Thrower()).setControllerAdvice(new ApiExceptionHandler()).build();
    }

    @Test
    void lostOptimisticLockIsAConflict() throws Exception {
        mvc.perform(get("/t/optimistic")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("The resource was changed by another request. Please retry."));
    }

    @Test
    void lostPessimisticLockIsAConflict() throws Exception {
        mvc.perform(get("/t/pessimistic")).andExpect(status().isConflict());
    }

    @Test
    void unknownPathIsNotFound() throws Exception {
        mvc.perform(get("/t/missing")).andExpect(status().isNotFound());
    }

    @Test
    void unexpectedErrorStaysGenericAndLeaksNothing() throws Exception {
        mvc.perform(get("/t/boom")).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred."));
    }

    @Test
    void unexpectedErrorIsWrittenToTheLogWithItsCause() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(ApiExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            mvc.perform(get("/t/boom")).andExpect(status().isInternalServerError());
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getThrowableProxy().getMessage()).isEqualTo("secret internal detail");
        });
    }

    @RestController
    static class Thrower {
        @GetMapping("/t/optimistic")
        String optimistic() {
            throw new ObjectOptimisticLockingFailureException(Object.class, "id");
        }

        @GetMapping("/t/pessimistic")
        String pessimistic() {
            throw new CannotAcquireLockException("lock");
        }

        @GetMapping("/t/missing")
        String missing() throws Exception {
            throw new NoResourceFoundException(HttpMethod.GET, "/api/v1/attendance/nonexistent");
        }

        @GetMapping("/t/boom")
        String boom() {
            throw new IllegalStateException("secret internal detail");
        }
    }
}
