package com.growdigitalbridge.performance.api;

import java.util.Set;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/** Parses the documented {@code page,size,sort} collection-endpoint parameters. */
final class PagingSupport {

    private PagingSupport() { }

    static Pageable of(int page, int size, String sort, String defaultProperty, Set<String> sortableProperties) {
        int boundedSize = Math.min(Math.max(size, 1), 200);
        // The row offset (page * size) must fit in an int; later pages are empty anyway.
        int boundedPage = Math.min(Math.max(page, 0), Integer.MAX_VALUE / boundedSize);
        return PageRequest.of(boundedPage, boundedSize, parseSort(sort, defaultProperty, sortableProperties));
    }

    private static Sort parseSort(String sort, String defaultProperty, Set<String> sortableProperties) {
        if (sort == null || sort.isBlank()) {
            return Sort.by(defaultProperty).ascending();
        }
        String[] parts = sort.split(",", 2);
        String property = parts[0].isBlank() ? defaultProperty : parts[0];
        if (!sortableProperties.contains(property)) {
            throw new InvalidQueryParameterException("Unsupported sort property. Supported properties: "
                    + String.join(", ", sortableProperties.stream().sorted().toList()) + ".");
        }
        boolean descending = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim());
        return descending ? Sort.by(property).descending() : Sort.by(property).ascending();
    }
}
