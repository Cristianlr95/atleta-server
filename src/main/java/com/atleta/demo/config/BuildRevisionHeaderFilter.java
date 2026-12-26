package com.atleta.demo.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;

/** Identifies the exact deployed revision on beta without exposing environment variables. */
@Component
@Profile("beta")
public class BuildRevisionHeaderFilter extends OncePerRequestFilter {

    private final String buildRevision;

    public BuildRevisionHeaderFilter(@Value("${RENDER_GIT_COMMIT:}") String revision) {
        this.buildRevision = revision != null && revision.matches("[0-9a-fA-F]{40}")
                ? revision.toLowerCase(Locale.ROOT) : null;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (buildRevision != null) {
            response.setHeader("X-Atleta-Build-Revision", buildRevision);
        }
        filterChain.doFilter(request, response);
    }
}
