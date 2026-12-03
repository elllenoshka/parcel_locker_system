package com.api.dto;

public class LockerResponse {
    private final String id;
    private final String address;
    private final String tz;
    private final FreeCells freeCells;

    public LockerResponse(String id, String address, String tz,
                          FreeCells freeCells) {
        {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("Locker id cannot be empty");
            }
            if (address == null || address.isBlank()) {
                throw new IllegalArgumentException("Locker address cannot be empty");
            }
            if (tz == null || tz.isBlank()) {
                throw new IllegalArgumentException("Locker timezone cannot be empty");
            }
            if (freeCells == null) {
                throw new IllegalArgumentException("Free cells cannot be null");
            }

            this.id = id;
            this.address = address;
            this.tz = tz;
            this.freeCells = freeCells;
        }
    }

    public String getId() {
        return id;
    }

    public String getAddress() {
        return address;
    }

    public String getTz() {
        return tz;
    }

    public FreeCells getFreeCells() {
        return freeCells;
    }
}
