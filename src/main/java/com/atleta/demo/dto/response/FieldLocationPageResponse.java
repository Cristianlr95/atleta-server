package com.atleta.demo.dto.response;

import java.util.List;

/** A bounded page of catalog results; no national-catalog count query is required. */
public record FieldLocationPageResponse(
        List<FieldLocationResponse> items,
        int page,
        int size,
        boolean hasMore
) {}
