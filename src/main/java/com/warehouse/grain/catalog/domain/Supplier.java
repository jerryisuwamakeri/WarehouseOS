package com.warehouse.grain.catalog.domain;

import com.warehouse.grain.common.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "suppliers")
@Getter
@Setter
@NoArgsConstructor
public class Supplier extends AuditableEntity {

    @Column(name = "code", nullable = false, length = 30, unique = true)
    private String code;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Column(name = "contact_person", length = 160)
    private String contactPerson;

    @Column(name = "phone", length = 40)
    private String phone;

    @Column(name = "email", length = 160)
    private String email;

    @Column(name = "origin_region", length = 160)
    private String originRegion;

    @Column(name = "active", nullable = false)
    private boolean active = true;
}
