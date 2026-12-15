
package com.api.dto;

public record ParcelWithVersion(
        ParcelItemResponse response,
        Long version
) {
}
