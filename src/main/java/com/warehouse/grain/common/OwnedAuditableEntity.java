package com.warehouse.grain.common;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.LastModifiedBy;

/**
 * Entities that record who touched them and guard against lost updates.
 * Applied to the two aggregates that concurrent operators contend over:
 * grain lots and dispatch orders.
 */
@MappedSuperclass
@Getter
@Setter
public abstract class OwnedAuditableEntity extends AuditableEntity {

    @CreatedBy
    @Column(name = "created_by", length = 60, updatable = false)
    private String createdBy;

    @LastModifiedBy
    @Column(name = "updated_by", length = 60)
    private String updatedBy;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;
}
