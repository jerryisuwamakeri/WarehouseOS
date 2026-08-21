-- =====================================================================
-- Warehouse Grain Management System - baseline schema
-- =====================================================================

-- ---------------------------------------------------------------------
-- Security
-- ---------------------------------------------------------------------
CREATE TABLE users (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    username        VARCHAR(60)  NOT NULL,
    email           VARCHAR(160) NOT NULL,
    password_hash   VARCHAR(120) NOT NULL,
    full_name       VARCHAR(160) NOT NULL,
    enabled         BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at      DATETIME(6)  NOT NULL,
    updated_at      DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_users_username (username),
    UNIQUE KEY uk_users_email (email)
) ENGINE=InnoDB;

CREATE TABLE user_roles (
    user_id   BIGINT      NOT NULL,
    role      VARCHAR(40) NOT NULL,
    PRIMARY KEY (user_id, role),
    CONSTRAINT fk_user_roles_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- Reference data
-- ---------------------------------------------------------------------
CREATE TABLE warehouses (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    code         VARCHAR(30)  NOT NULL,
    name         VARCHAR(160) NOT NULL,
    location     VARCHAR(255),
    active       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at   DATETIME(6)  NOT NULL,
    updated_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_warehouses_code (code)
) ENGINE=InnoDB;

-- Per-commodity agronomic thresholds. These drive grading and spoilage risk.
CREATE TABLE grain_types (
    id                        BIGINT        NOT NULL AUTO_INCREMENT,
    code                      VARCHAR(30)   NOT NULL,
    name                      VARCHAR(120)  NOT NULL,
    -- Moisture at or below which the grain is considered safe for long storage.
    safe_moisture_pct         DECIMAL(5,2)  NOT NULL,
    -- Moisture above which the lot must be dried before it can be binned.
    critical_moisture_pct     DECIMAL(5,2)  NOT NULL,
    -- Temperature at or below which respiration and insect activity stay suppressed.
    safe_temperature_c        DECIMAL(5,2)  NOT NULL,
    critical_temperature_c    DECIMAL(5,2)  NOT NULL,
    -- Regulatory ceiling for total aflatoxin.
    max_aflatoxin_ppb         DECIMAL(8,2)  NOT NULL DEFAULT 10.00,
    -- Baseline shelf life at safe moisture and temperature, used to derive expiry.
    default_shelf_life_days   INT           NOT NULL,
    -- Reference bulk density, used when converting bin volume to holding capacity.
    test_weight_kg_hl         DECIMAL(6,2),
    active                    BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at                DATETIME(6)   NOT NULL,
    updated_at                DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_grain_types_code (code)
) ENGINE=InnoDB;

CREATE TABLE suppliers (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    code           VARCHAR(30)  NOT NULL,
    name           VARCHAR(160) NOT NULL,
    contact_person VARCHAR(160),
    phone          VARCHAR(40),
    email          VARCHAR(160),
    origin_region  VARCHAR(160),
    active         BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at     DATETIME(6)  NOT NULL,
    updated_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_suppliers_code (code)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- Storage topology
-- ---------------------------------------------------------------------
CREATE TABLE storage_bins (
    id             BIGINT        NOT NULL AUTO_INCREMENT,
    warehouse_id   BIGINT        NOT NULL,
    code           VARCHAR(30)   NOT NULL,
    name           VARCHAR(160)  NOT NULL,
    bin_type       VARCHAR(30)   NOT NULL,
    capacity_kg    DECIMAL(14,3) NOT NULL,
    -- Denormalised sum of lot quantities held in this bin. Maintained by the
    -- movement service inside the same transaction as the movement itself.
    occupied_kg    DECIMAL(14,3) NOT NULL DEFAULT 0,
    aerated        BOOLEAN       NOT NULL DEFAULT FALSE,
    status         VARCHAR(30)   NOT NULL DEFAULT 'AVAILABLE',
    created_at     DATETIME(6)   NOT NULL,
    updated_at     DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_storage_bins_wh_code (warehouse_id, code),
    CONSTRAINT fk_storage_bins_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouses (id)
) ENGINE=InnoDB;

CREATE INDEX ix_storage_bins_warehouse ON storage_bins (warehouse_id, status);

-- ---------------------------------------------------------------------
-- Lots - the unit of traceability
-- ---------------------------------------------------------------------
CREATE TABLE grain_lots (
    id                      BIGINT        NOT NULL AUTO_INCREMENT,
    lot_code                VARCHAR(40)   NOT NULL,
    grain_type_id           BIGINT        NOT NULL,
    warehouse_id            BIGINT        NOT NULL,
    storage_bin_id          BIGINT,
    supplier_id             BIGINT,

    received_quantity_kg    DECIMAL(14,3) NOT NULL,
    quantity_kg             DECIMAL(14,3) NOT NULL,
    -- Quantity committed to dispatch orders but not yet shipped.
    reserved_quantity_kg    DECIMAL(14,3) NOT NULL DEFAULT 0,

    harvest_date            DATE,
    intake_date             DATE          NOT NULL,
    -- Drives FEFO. Derived at intake from shelf life, and re-derived when a
    -- quality inspection materially changes the condition of the lot.
    expiry_date             DATE          NOT NULL,

    status                  VARCHAR(30)   NOT NULL,
    grade                   VARCHAR(20),

    -- Latest observed condition, denormalised from condition_readings so that
    -- inventory listings and risk sweeps do not need a correlated subquery.
    current_moisture_pct    DECIMAL(5,2),
    current_temperature_c   DECIMAL(5,2),
    last_reading_at         DATETIME(6),

    spoilage_risk_score     INT,
    spoilage_risk_level     VARCHAR(20),
    last_assessed_at        DATETIME(6),

    notes                   VARCHAR(1000),
    created_at              DATETIME(6)   NOT NULL,
    updated_at              DATETIME(6)   NOT NULL,
    created_by              VARCHAR(60),
    updated_by              VARCHAR(60),
    version                 BIGINT        NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_grain_lots_code (lot_code),
    CONSTRAINT fk_grain_lots_grain_type FOREIGN KEY (grain_type_id)  REFERENCES grain_types (id),
    CONSTRAINT fk_grain_lots_warehouse  FOREIGN KEY (warehouse_id)   REFERENCES warehouses (id),
    CONSTRAINT fk_grain_lots_bin        FOREIGN KEY (storage_bin_id) REFERENCES storage_bins (id),
    CONSTRAINT fk_grain_lots_supplier   FOREIGN KEY (supplier_id)    REFERENCES suppliers (id),
    CONSTRAINT ck_grain_lots_qty        CHECK (quantity_kg >= 0 AND reserved_quantity_kg >= 0)
) ENGINE=InnoDB;

-- FIFO picking: oldest intake first, within a type/status window.
CREATE INDEX ix_grain_lots_fifo ON grain_lots (grain_type_id, status, intake_date, id);
-- FEFO picking: earliest expiry first.
CREATE INDEX ix_grain_lots_fefo ON grain_lots (grain_type_id, status, expiry_date, id);
CREATE INDEX ix_grain_lots_warehouse ON grain_lots (warehouse_id, status);
CREATE INDEX ix_grain_lots_bin ON grain_lots (storage_bin_id);
CREATE INDEX ix_grain_lots_risk ON grain_lots (spoilage_risk_level, spoilage_risk_score);

-- ---------------------------------------------------------------------
-- Condition monitoring - moisture and temperature time series
-- ---------------------------------------------------------------------
CREATE TABLE condition_readings (
    id                BIGINT        NOT NULL AUTO_INCREMENT,
    grain_lot_id      BIGINT        NOT NULL,
    storage_bin_id    BIGINT,
    recorded_at       DATETIME(6)   NOT NULL,
    moisture_pct      DECIMAL(5,2),
    temperature_c     DECIMAL(5,2),
    humidity_pct      DECIMAL(5,2),
    co2_ppm           INT,
    source            VARCHAR(20)   NOT NULL DEFAULT 'MANUAL',
    sensor_ref        VARCHAR(60),
    recorded_by       VARCHAR(60),
    created_at        DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_readings_lot FOREIGN KEY (grain_lot_id)   REFERENCES grain_lots (id) ON DELETE CASCADE,
    CONSTRAINT fk_readings_bin FOREIGN KEY (storage_bin_id) REFERENCES storage_bins (id)
) ENGINE=InnoDB;

CREATE INDEX ix_readings_lot_time ON condition_readings (grain_lot_id, recorded_at DESC);

-- ---------------------------------------------------------------------
-- Quality grading
-- ---------------------------------------------------------------------
CREATE TABLE quality_inspections (
    id                    BIGINT        NOT NULL AUTO_INCREMENT,
    grain_lot_id          BIGINT        NOT NULL,
    inspected_at          DATETIME(6)   NOT NULL,
    inspection_type       VARCHAR(30)   NOT NULL,
    moisture_pct          DECIMAL(5,2)  NOT NULL,
    temperature_c         DECIMAL(5,2),
    foreign_matter_pct    DECIMAL(5,2)  NOT NULL DEFAULT 0,
    broken_grains_pct     DECIMAL(5,2)  NOT NULL DEFAULT 0,
    insect_damage_pct     DECIMAL(5,2)  NOT NULL DEFAULT 0,
    mould_damage_pct      DECIMAL(5,2)  NOT NULL DEFAULT 0,
    aflatoxin_ppb         DECIMAL(8,2),
    test_weight_kg_hl     DECIMAL(6,2),
    -- Grade the rules engine computed from the measurements above.
    computed_grade        VARCHAR(20)   NOT NULL,
    -- Grade actually assigned; differs only when an inspector overrides.
    assigned_grade        VARCHAR(20)   NOT NULL,
    override_reason       VARCHAR(500),
    inspector             VARCHAR(60)   NOT NULL,
    notes                 VARCHAR(1000),
    created_at            DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_inspections_lot FOREIGN KEY (grain_lot_id) REFERENCES grain_lots (id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE INDEX ix_inspections_lot_time ON quality_inspections (grain_lot_id, inspected_at DESC);

-- ---------------------------------------------------------------------
-- Spoilage risk
-- ---------------------------------------------------------------------
CREATE TABLE spoilage_assessments (
    id                     BIGINT       NOT NULL AUTO_INCREMENT,
    grain_lot_id           BIGINT       NOT NULL,
    assessed_at            DATETIME(6)  NOT NULL,
    score                  INT          NOT NULL,
    risk_level             VARCHAR(20)  NOT NULL,
    -- Per-factor contributions, serialised as JSON for audit and explanation.
    factors_json           TEXT         NOT NULL,
    -- Remaining safe storage days implied by current moisture and temperature.
    allowable_storage_days INT,
    recommended_action     VARCHAR(500),
    triggered_by           VARCHAR(40)  NOT NULL,
    created_at             DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_assessments_lot FOREIGN KEY (grain_lot_id) REFERENCES grain_lots (id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE INDEX ix_assessments_lot_time ON spoilage_assessments (grain_lot_id, assessed_at DESC);

-- ---------------------------------------------------------------------
-- Stock ledger - append-only record of every quantity change
-- ---------------------------------------------------------------------
CREATE TABLE stock_movements (
    id                  BIGINT        NOT NULL AUTO_INCREMENT,
    grain_lot_id        BIGINT        NOT NULL,
    movement_type       VARCHAR(30)   NOT NULL,
    -- Signed: positive adds to the lot, negative removes from it.
    quantity_kg         DECIMAL(14,3) NOT NULL,
    -- Lot balance immediately after this movement, for point-in-time queries.
    balance_after_kg    DECIMAL(14,3) NOT NULL,
    from_bin_id         BIGINT,
    to_bin_id           BIGINT,
    reference_type      VARCHAR(40),
    reference_id        BIGINT,
    reason              VARCHAR(500),
    occurred_at         DATETIME(6)   NOT NULL,
    performed_by        VARCHAR(60)   NOT NULL,
    created_at          DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_movements_lot      FOREIGN KEY (grain_lot_id) REFERENCES grain_lots (id),
    CONSTRAINT fk_movements_from_bin FOREIGN KEY (from_bin_id)  REFERENCES storage_bins (id),
    CONSTRAINT fk_movements_to_bin   FOREIGN KEY (to_bin_id)    REFERENCES storage_bins (id)
) ENGINE=InnoDB;

CREATE INDEX ix_movements_lot_time ON stock_movements (grain_lot_id, occurred_at DESC);
CREATE INDEX ix_movements_type_time ON stock_movements (movement_type, occurred_at DESC);

-- ---------------------------------------------------------------------
-- Dispatch - FIFO/FEFO allocation
-- ---------------------------------------------------------------------
CREATE TABLE dispatch_orders (
    id                     BIGINT        NOT NULL AUTO_INCREMENT,
    order_code             VARCHAR(40)   NOT NULL,
    grain_type_id          BIGINT        NOT NULL,
    warehouse_id           BIGINT,
    customer_name          VARCHAR(160)  NOT NULL,
    requested_quantity_kg  DECIMAL(14,3) NOT NULL,
    allocated_quantity_kg  DECIMAL(14,3) NOT NULL DEFAULT 0,
    dispatched_quantity_kg DECIMAL(14,3) NOT NULL DEFAULT 0,
    -- FIFO (oldest intake first) or FEFO (earliest expiry first).
    picking_strategy       VARCHAR(10)   NOT NULL,
    -- Optional floor on lot quality; lots below this grade are skipped.
    minimum_grade          VARCHAR(20),
    required_by            DATE,
    status                 VARCHAR(30)   NOT NULL,
    created_at             DATETIME(6)   NOT NULL,
    updated_at             DATETIME(6)   NOT NULL,
    created_by             VARCHAR(60),
    updated_by             VARCHAR(60),
    version                BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_dispatch_orders_code (order_code),
    CONSTRAINT fk_dispatch_grain_type FOREIGN KEY (grain_type_id) REFERENCES grain_types (id),
    CONSTRAINT fk_dispatch_warehouse  FOREIGN KEY (warehouse_id)  REFERENCES warehouses (id)
) ENGINE=InnoDB;

CREATE INDEX ix_dispatch_orders_status ON dispatch_orders (status, required_by);

CREATE TABLE dispatch_allocations (
    id                     BIGINT        NOT NULL AUTO_INCREMENT,
    dispatch_order_id      BIGINT        NOT NULL,
    grain_lot_id           BIGINT        NOT NULL,
    allocated_quantity_kg  DECIMAL(14,3) NOT NULL,
    dispatched_quantity_kg DECIMAL(14,3) NOT NULL DEFAULT 0,
    -- Position in the pick list, as produced by the chosen strategy.
    pick_sequence          INT           NOT NULL,
    status                 VARCHAR(30)   NOT NULL,
    created_at             DATETIME(6)   NOT NULL,
    updated_at             DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_allocation_order_lot (dispatch_order_id, grain_lot_id),
    CONSTRAINT fk_allocations_order FOREIGN KEY (dispatch_order_id) REFERENCES dispatch_orders (id) ON DELETE CASCADE,
    CONSTRAINT fk_allocations_lot   FOREIGN KEY (grain_lot_id)      REFERENCES grain_lots (id)
) ENGINE=InnoDB;

CREATE INDEX ix_allocations_lot ON dispatch_allocations (grain_lot_id);
