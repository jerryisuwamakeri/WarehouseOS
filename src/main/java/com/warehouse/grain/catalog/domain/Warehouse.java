package com.warehouse.grain.catalog.domain;

import com.warehouse.grain.common.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "warehouses")
@Getter
@Setter
@NoArgsConstructor
public class Warehouse extends AuditableEntity {

    @Column(name = "code", nullable = false, length = 30, unique = true)
    private String code;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Column(name = "location", length = 255)
    private String location;

    @Column(name = "active", nullable = false)
    private boolean active = true;
}
