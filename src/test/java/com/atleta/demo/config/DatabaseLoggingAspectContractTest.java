package com.atleta.demo.config;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatabaseLoggingAspectContractTest {
    private final DatabaseLoggingAspect aspect = new DatabaseLoggingAspect();

    @AfterEach
    void clearContext() { MDC.clear(); }

    private ProceedingJoinPoint joinPoint() {
        var point = mock(ProceedingJoinPoint.class);
        var signature = mock(Signature.class);
        when(signature.getName()).thenReturn("query");
        when(point.getSignature()).thenReturn(signature);
        when(point.getTarget()).thenReturn(this);
        return point;
    }

    @Test
    void repositoryAdviceSetsOnlyItsContextAndReturnsOriginalValue() throws Throwable {
        MDC.put("traceId", "test");
        var point = joinPoint();
        var marker = new Object();
        when(point.proceed()).thenAnswer(args -> {
            assertEquals("query", MDC.get("dbOperation"));
            assertEquals(getClass().getSimpleName(), MDC.get("repository"));
            assertNull(MDC.get("serviceOperation"));
            Thread.sleep(110);
            return marker;
        });
        assertSame(marker, aspect.logRepositoryMethods(point));
        assertNull(MDC.get("dbOperation"));
        assertNull(MDC.get("repository"));
        assertEquals("test", MDC.get("traceId"));
        verify(point).proceed();
    }

    @Test
    void serviceAdviceSetsItsOwnContextAndPropagatesExceptionsUnchanged() throws Throwable {
        var point = joinPoint();
        var error = new IllegalStateException("broken");
        when(point.proceed()).thenAnswer(args -> {
            assertEquals("query", MDC.get("serviceOperation"));
            assertEquals(getClass().getSimpleName(), MDC.get("service"));
            assertNull(MDC.get("dbOperation"));
            throw error;
        });
        assertSame(error, assertThrows(IllegalStateException.class, () -> aspect.logServiceMethods(point)));
        assertNull(MDC.get("serviceOperation"));
        assertNull(MDC.get("service"));
    }

    @Test
    void cleanupRunsForNonExceptionThrowablesAndFastSuccess() throws Throwable {
        var point = joinPoint();
        var error = new AssertionError("broken");
        when(point.proceed()).thenThrow(error);
        assertSame(error, assertThrows(AssertionError.class, () -> aspect.logRepositoryMethods(point)));
        assertNull(MDC.get("dbOperation"));
        assertNull(MDC.get("repository"));
        var fast = joinPoint();
        when(fast.proceed()).thenReturn("ok");
        assertEquals("ok", aspect.logServiceMethods(fast));
        assertNull(MDC.get("serviceOperation"));
        assertNull(MDC.get("service"));
    }
}
