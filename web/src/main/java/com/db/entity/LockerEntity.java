
package com.db.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "locker")
public class LockerEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "address", nullable = false)
    private String address;

    @Column(name = "tz", nullable = false)
    private String tz;

    public LockerEntity() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String getTz() {
        return tz;
    }

    public void setTz(String tz) {
        this.tz = tz;
    }
}
