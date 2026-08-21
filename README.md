# Warehouse Grain Management System

Lot-level inventory management for multi-site grain storage: goods intake, bin
allocation, moisture and temperature monitoring, quality grading, spoilage risk
scoring, and FIFO/FEFO dispatch.

| | |
|---|---|
| **Backend** | Java 17, Spring Boot 3.5.16, Spring Security (JWT), Spring Data JPA |
| **Database** | MySQL 8/9, schema managed by Flyway |
| **Frontend** | Vue 3 — not yet implemented |
| **API** | 57 REST endpoints, OpenAPI 3 documented |
| **Tests** | 65 (36 unit, 29 integration) |

---

## Contents

1. [Requirements](#requirements)
2. [Quick start](#quick-start)
3. [Configuration](#configuration)
4. [Authentication and roles](#authentication-and-roles)
5. [Domain model](#domain-model)
6. [Business rules](#business-rules)
   - [Stock ledger](#stock-ledger)
   - [Quality grading](#quality-grading)
   - [Spoilage risk](#spoilage-risk)
   - [FIFO and FEFO allocation](#fifo-and-fefo-allocation)
7. [API reference](#api-reference)
8. [Error handling](#error-handling)
9. [Database schema](#database-schema)
10. [Reference data](#reference-data)
11. [Testing](#testing)
12. [Project structure](#project-structure)
13. [Production checklist](#production-checklist)

---

## Requirements

| Component | Version | Notes |
|---|---|---|
| JDK | 17 or later | Temurin 17 verified |
| MySQL | 8.0 or later | 9.7 verified |
| Maven | not required | `mvnw` wrapper is included |
| Node.js | 20+ | only for the future frontend |

---

## Quick start

### 1. Create the database

```sql
CREATE DATABASE grain_wms CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'grain_app'@'localhost' IDENTIFIED BY 'grain_app_pw';
GRANT ALL PRIVILEGES ON grain_wms.* TO 'grain_app'@'localhost';
FLUSH PRIVILEGES;
```

### 2. Run the application

```bash
cd backend
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Flyway creates the schema and inserts reference data on first start. The `dev`
profile additionally seeds eight sample lots (see [Sample data](#sample-data)).

### 3. Verify

```bash
curl -s -X POST http://localhost:8080/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"Admin@123"}'
```

| Endpoint | URL |
|---|---|
| API base | `http://localhost:8080/api` |
| OpenAPI UI | `http://localhost:8080/swagger-ui.html` |
| OpenAPI JSON | `http://localhost:8080/v3/api-docs` |
| Health | `http://localhost:8080/actuator/health` |

### Building a distributable JAR

```bash
cd backend
./mvnw clean package
java -jar target/grain-1.0.0.jar --spring.profiles.active=dev
```

---

## Configuration

### Environment variables

All have development defaults in `backend/src/main/resources/application.yml`.

| Variable | Default | Description |
|---|---|---|
| `DB_HOST` | `localhost` | MySQL host |
| `DB_PORT` | `3306` | MySQL port |
| `DB_NAME` | `grain_wms` | Database name |
| `DB_USER` | `grain_app` | Database user |
| `DB_PASSWORD` | `grain_app_pw` | Database password |
| `SERVER_PORT` | `8080` | HTTP listen port |
| `JWT_SECRET` | development value | HMAC signing key, minimum 32 bytes |

### Application properties

#### Security — `app.security.jwt`

| Property | Default | Description |
|---|---|---|
| `secret` | development value | HS256 signing key |
| `issuer` | `grain-wms` | JWT `iss` claim, validated on parse |
| `access-token-ttl` | `8h` | Access token lifetime |
| `refresh-token-ttl` | `7d` | Refresh token lifetime |

#### CORS — `app.cors`

| Property | Default | Description |
|---|---|---|
| `allowed-origins` | `http://localhost:5173`, `http://127.0.0.1:5173` | Permitted origin patterns |

#### Grading — `app.grading.tiers.{A,B,C}`

| Property | A | B | C | Description |
|---|---|---|---|---|
| `moisture-margin-pct` | 0.0 | 1.0 | 2.5 | Allowance above the commodity's `safe_moisture_pct` |
| `foreign-matter-pct` | 1.0 | 2.0 | 4.0 | Maximum foreign matter |
| `broken-grains-pct` | 2.0 | 4.0 | 7.0 | Maximum broken grains |
| `insect-damage-pct` | 0.5 | 1.5 | 3.0 | Maximum insect damage |
| `mould-damage-pct` | 0.5 | 1.0 | 2.0 | Maximum mould damage |
| `aflatoxin-ppb` | 4.0 | 10.0 | 20.0 | Maximum total aflatoxin |
| `test-weight-ratio` | 0.97 | 0.94 | 0.90 | Minimum bulk density as a fraction of the commodity reference |

#### Spoilage — `app.spoilage`

| Property | Default | Description |
|---|---|---|
| `moisture-halving-points` | `1.0` | Moisture points above safe that halve allowable storage time |
| `temperature-halving-degrees` | `5.0` | Degrees Celsius above safe that halve allowable storage time |
| `max-shelf-life-extension-factor` | `1.5` | Ceiling on credit for below-safe conditions, as a multiple of shelf life |
| `reading-freshness-days` | `14` | Age beyond which a reading is treated as stale |
| `stale-penalty-ratio` | `0.40` | Minimum risk fraction applied to a stale measurement |
| `unmeasured-penalty-ratio` | `0.50` | Risk fraction applied to a never-measured factor |
| `uninspected-penalty-ratio` | `0.50` | Risk fraction applied when a lot has no inspection |
| `trend-window-size` | `5` | Readings used to compute the moisture trend |
| `trend-alert-pct-per-week` | `0.5` | Weekly moisture rise that saturates the trend factor |
| `reference-mould-damage-pct` | `2.0` | Mould damage that saturates the quality factor |
| `reference-insect-damage-pct` | `3.0` | Insect damage that saturates the quality factor |
| `sweep-enabled` | `true` | Enables the scheduled re-assessment job |
| `sweep-batch-size` | `200` | Lots re-assessed per sweep |
| `sweep-cron` | `0 0 */6 * * *` | Sweep schedule |

#### Sample data — `app.demo-data` (dev profile only)

| Property | Default | Description |
|---|---|---|
| `enabled` | `true` | Seeds sample lots on first start; skipped once any lot exists |

---

## Authentication and roles

### Token flow

```
POST /api/auth/login      credentials  -> accessToken + refreshToken
POST /api/auth/refresh    refreshToken -> accessToken + refreshToken
```

Send the access token on every request:

```
Authorization: Bearer <accessToken>
```

Tokens are signed HS256 JWTs and are not tracked server-side. A token remains
valid until it expires; there is no revocation list.

### Roles

| Role | Permitted operations |
|---|---|
| `ADMIN` | All operations, including warehouses, grain types, and grading thresholds |
| `WAREHOUSE_MANAGER` | Intake, transfer, split, adjust, dispose, bins, suppliers, dispatch |
| `QUALITY_INSPECTOR` | Inspections, grade assignment and override, hold and release |
| `OPERATOR` | Record condition readings, read inventory |

All authenticated users may read. Roles are additive: a user may hold several.

### Seeded users

Created by migration `V2__reference_data.sql`. Passwords are BCrypt cost 10.

| Username | Password | Roles |
|---|---|---|
| `admin` | `Admin@123` | `ADMIN`, `WAREHOUSE_MANAGER`, `QUALITY_INSPECTOR`, `OPERATOR` |
| `manager` | `Manager@123` | `WAREHOUSE_MANAGER`, `OPERATOR` |
| `inspector` | `Inspector@123` | `QUALITY_INSPECTOR`, `OPERATOR` |
| `operator` | `Operator@123` | `OPERATOR` |

These are bootstrap credentials. Rotate them before any deployment.

### Public endpoints

`/api/auth/login`, `/api/auth/refresh`, `/actuator/health`, `/actuator/info`,
`/v3/api-docs/**`, `/swagger-ui/**`. Everything else requires authentication.

---

## Domain model

A **lot** is the unit of traceability: one commodity, received on one date from
one supplier, held in one bin. All other records reference a lot.

```
Warehouse ──< StorageBin ──< GrainLot >── GrainType
                                │            └─ safe/critical thresholds
                                │
                                ├──< ConditionReading     moisture, temperature, humidity, CO2
                                ├──< QualityInspection    measurements and grade
                                ├──< SpoilageAssessment   score and factor breakdown
                                ├──< StockMovement        append-only quantity ledger
                                └──< DispatchAllocation >── DispatchOrder
                                                              └─ GrainType, Warehouse
GrainLot >── Supplier
```

### Lot lifecycle

```
                 intake
                   │
                   ▼
           ┌───────────────┐   inspection: grade A/B/C   ┌───────────┐
           │ IN_QUARANTINE │ ──────────────────────────► │ AVAILABLE │
           └───────────────┘                             └───────────┘
                   │                                       │   ▲   │
                   │ inspection: grade REJECT              │   │   │ dispatch to zero
                   ▼                                       │   │   ▼
              ┌──────────┐  release (requires grade A/B/C) │   │  ┌──────────┐
              │ ON_HOLD  │ ────────────────────────────────┘   │  │ DEPLETED │
              └──────────┘                            hold ────┘  └──────────┘
                   │
                   │ dispose all
                   ▼
             ┌──────────┐
             │ DISPOSED │
             └──────────┘
```

| Status | Pickable | Description |
|---|---|---|
| `IN_QUARANTINE` | no | Received, awaiting inspection |
| `AVAILABLE` | yes | Graded and cleared for dispatch |
| `ON_HOLD` | no | Frozen pending a decision |
| `DEPLETED` | no | Quantity reached zero |
| `DISPOSED` | no | Written off |

Two rules govern transitions:

- A lot cannot be released without a grade, and never if graded `REJECT`.
- A lot graded `REJECT` moves to `ON_HOLD`, not `DISPOSED`. Disposal is a
  separate, explicit operation.

### Enumerations

| Type | Values |
|---|---|
| `LotStatus` | `IN_QUARANTINE`, `AVAILABLE`, `ON_HOLD`, `DEPLETED`, `DISPOSED` |
| `GrainGrade` | `A`, `B`, `C`, `REJECT`, `UNGRADED` |
| `BinType` | `SILO`, `FLAT_STORE`, `BUNKER`, `BAG_STACK` |
| `BinStatus` | `AVAILABLE`, `QUARANTINE`, `MAINTENANCE`, `DECOMMISSIONED` |
| `MovementType` | `INTAKE`, `TRANSFER`, `SPLIT_OUT`, `SPLIT_IN`, `DISPATCH`, `ADJUSTMENT`, `SHRINKAGE`, `DISPOSAL` |
| `DispatchStatus` | `DRAFT`, `PARTIALLY_ALLOCATED`, `ALLOCATED`, `PARTIALLY_DISPATCHED`, `DISPATCHED`, `CANCELLED` |
| `AllocationStatus` | `RESERVED`, `PARTIALLY_DISPATCHED`, `DISPATCHED`, `RELEASED` |
| `PickingStrategy` | `FIFO`, `FEFO` |
| `InspectionType` | `INTAKE`, `PERIODIC`, `FOR_CAUSE`, `PRE_DISPATCH` |
| `ReadingSource` | `MANUAL`, `SENSOR`, `INSPECTION` |
| `RiskLevel` | `LOW`, `MODERATE`, `HIGH`, `CRITICAL` |
| `RiskFactor` | `MOISTURE`, `TEMPERATURE`, `STORAGE_LIFE`, `QUALITY`, `MOISTURE_TREND`, `STORAGE_CONDITIONS` |
| `AssessmentTrigger` | `SCHEDULED`, `READING`, `INSPECTION`, `MANUAL`, `MOVEMENT` |
| `Role` | `ADMIN`, `WAREHOUSE_MANAGER`, `QUALITY_INSPECTOR`, `OPERATOR` |

### Lot identifiers

Lot codes are generated as `{GRAIN_CODE}-{yyyyMMdd}-{nnn}`, for example
`MAIZE-20260821-001`. The sequence restarts daily per commodity. Child lots
created by a split append `-S{n}`: `MAIZE-20260821-001-S1`.

Dispatch orders use `DO-{yyyyMMdd}-{nnn}`.

---

## Business rules

### Stock ledger

`StockLedgerService` is the only component that changes a lot's quantity. Each
call applies the quantity change, updates the holding bin's occupancy, and
appends a `StockMovement` row within a single transaction.

Each ledger row stores `balance_after_kg`, so a lot's balance at any past
instant is a single indexed read rather than a replay of history.

| Movement | Quantity effect | Bin effect |
|---|---|---|
| `INTAKE` | `+` | destination `+` |
| `SPLIT_IN` | `+` | destination `+` |
| `ADJUSTMENT` | `+` or `−` | matching |
| `SPLIT_OUT` | `−` | source `−` |
| `DISPATCH` | `−` | source `−` |
| `SHRINKAGE` | `−` | source `−` |
| `DISPOSAL` | `−` | source `−` |
| `TRANSFER` | none | source `−`, destination `+` |

A lot occupies exactly one bin. `TRANSFER` therefore always moves the entire
lot and never changes its quantity. To relocate part of a lot, split it first;
the child lot carries a derived code and inherits provenance, condition, and
grade from its parent.

`POST /api/lots/{id}/adjust` takes the **counted** quantity rather than a delta.
A shortfall is recorded as `SHRINKAGE`, a surplus as `ADJUSTMENT`. An adjustment
below the currently reserved quantity is rejected.

### Quality grading

`GradingService` maps laboratory measurements to a grade.

Two hard limits are evaluated first and reject outright, regardless of every
other measurement. Both are defined per grain type:

| Limit | Source column | Effect |
|---|---|---|
| Moisture above critical | `grain_types.critical_moisture_pct` | `REJECT` — lot must be dried before it can be graded |
| Aflatoxin above ceiling | `grain_types.max_aflatoxin_ppb` | `REJECT` — not fit for consumption |

If neither applies, tiers A, B, then C are evaluated in order. A lot takes the
first grade whose **every** tolerance it meets; if it meets none, it is
`REJECT`. The worst single measurement therefore determines the grade.

A criterion that was not measured cannot fail. Test weight is only checked when
both the measurement and the commodity's reference density are present.

The response includes `limitingFactors`: the tolerances that prevented the next
grade up, each with the measured value and the limit.

**Overrides.** An inspector may assign a different grade by supplying
`assignedGrade` with a non-empty `overrideReason`. Both the computed and the
assigned grade are stored. An override to a dispatchable grade is refused when
either hard limit is breached.

**Effects of recording an inspection.** In one transaction, the service:

1. stores the inspection,
2. copies moisture and temperature into the condition reading history,
3. sets the lot grade,
4. recalculates the lot's expiry date from the measured condition,
5. moves the lot out of `IN_QUARANTINE` if the grade permits, or to `ON_HOLD` if
   the grade is `REJECT`,
6. re-runs the spoilage assessment.

### Spoilage risk

`SpoilageRiskEngine` produces a score from 0 to 100 with a per-factor
breakdown. The six factor weights sum to 100, so points read as a percentage.

| Factor | Weight | Basis |
|---|---|---|
| `MOISTURE` | 30 | Position between the commodity's safe and critical moisture |
| `STORAGE_LIFE` | 25 | Days in store against allowable storage time |
| `TEMPERATURE` | 20 | Position between safe and critical temperature |
| `QUALITY` | 15 | Worst of mould, insect damage, aflatoxin, and grade |
| `MOISTURE_TREND` | 7 | Rate of moisture change across recent readings |
| `STORAGE_CONDITIONS` | 3 | Bin type and whether it is aerated |

| Band | Score |
|---|---|
| `LOW` | 0–24 |
| `MODERATE` | 25–49 |
| `HIGH` | 50–74 |
| `CRITICAL` | 75–100 |

#### Allowable storage time

```
allowableDays = shelfLifeDays
              × 2 ^ (−(moisture − safeMoisture) / moistureHalvingPoints)
              × 2 ^ (−(temperature − safeTemperature) / temperatureHalvingDegrees)

capped at shelfLifeDays × maxShelfLifeExtensionFactor
```

With default constants, allowable storage time halves for each percentage point
of moisture above the safe level, and halves again for each 5 °C above the safe
temperature. Conditions below both safe levels extend the figure, up to 1.5×
the baseline shelf life.

This value sets a lot's expiry date at intake and after every inspection.
Expiry therefore reflects measured condition rather than age alone, which is
what makes FEFO meaningful for grain: a lot received wet this week can expire
before a dry lot received last season.

#### Handling of missing data

| Situation | Effect |
|---|---|
| Factor never measured | Risk fraction `unmeasured-penalty-ratio` (0.50) |
| Reading older than `reading-freshness-days` | Risk fraction floored at `stale-penalty-ratio` (0.40) |
| Lot never inspected | Quality factor set to `uninspected-penalty-ratio` (0.50) |
| Fewer than two moisture readings | Trend factor contributes 0 |

Lots that have never been assessed are reported separately from `LOW` on the
dashboard.

#### When assessments run

| Trigger | Cause |
|---|---|
| `MOVEMENT` | Intake, transfer, split, adjustment |
| `READING` | A condition reading newer than the lot's current one |
| `INSPECTION` | A quality inspection |
| `MANUAL` | `POST /api/lots/{id}/spoilage-assessments` |
| `SCHEDULED` | Sweep job, default every six hours |

The sweep processes `sweep-batch-size` lots per run, ordered by staleness with
never-assessed lots first. A failure on one lot is logged and does not stop the
run.

#### Example output

```
score 77 (CRITICAL), 20 days safe storage remaining
   Moisture level           15.8 / 30    Moisture 14.60% against safe 12.50%, critical 16.50%
   Temperature              18.0 / 20    Temperature 29.00 C against safe 20.00 C, critical 30.00 C
   Storage life consumed    25.0 / 25    Lot passed its expiry date of 2026-05-03
   Quality indicators       13.5 / 15    Mould damage at 1.8%
   Moisture trend            1.2 / 7     Moisture rising 0.09% per week across the last 5 readings
   Storage conditions        3.0 / 3     Held in a non-aerated bunker
   ACTION: Immediately: prioritise this lot for dispatch; roughly 20 days of
           safe storage remain at current conditions.
```

### FIFO and FEFO allocation

Fulfilment has two steps.

**Allocation** reserves stock against specific lots without moving anything. It
increases `reserved_quantity_kg` on each lot and produces `DispatchAllocation`
rows numbered in pick order. Candidate rows are locked with
`SELECT … FOR UPDATE` for the duration of the transaction, so two concurrent
orders cannot reserve the same quantity.

**Dispatch** converts reservations into `DISPATCH` ledger movements. It releases
the reservation before reducing the balance, so available quantity never goes
negative mid-operation.

| Strategy | Ordering |
|---|---|
| `FIFO` | `intake_date` ascending, then lot id |
| `FEFO` | `expiry_date` ascending, then `intake_date`, then lot id |

Candidate lots must satisfy all of:

- matching `grain_type_id`;
- status `AVAILABLE`;
- `quantity_kg − reserved_quantity_kg > 0`;
- matching `warehouse_id`, when the order specifies one;
- grade at or above `minimumGrade`, when specified — `REJECT` and `UNGRADED`
  are never eligible;
- not past `expiry_date`, unless `includeExpired` is set.

At most 200 lots are considered per order.

Allocation is re-runnable: it only allocates the outstanding quantity, so an
order left short by thin stock can be topped up once more arrives. If the same
lot is picked again, the existing allocation line grows rather than duplicating.
A shortfall is reported in the response, not raised as an error.

`POST /api/dispatch-orders/pick-list-preview` runs the same planner without
reserving anything, using non-locking queries.

```
Request: 60,000 kg maize, minimum grade C

FIFO   1. MAIZE-20260423-001   60000 kg   intake 2026-04-23   expiry 2027-06-02

FEFO   1. MAIZE-20260821-001   50000 kg   intake 2026-08-21   expiry 2026-09-06
       2. MAIZE-20260423-001   10000 kg   intake 2026-04-23   expiry 2027-06-02
```

---

## API reference

Base path `/api`. All endpoints require `Authorization: Bearer <token>` unless
listed as public. The **Role** column lists the roles permitted to call the
endpoint; blank means any authenticated user.

### Pagination

Paged endpoints accept `page` (0-based), `size`, and `sort` (`field,asc|desc`)
and return:

```json
{
  "content": [],
  "page": 0,
  "size": 25,
  "totalElements": 0,
  "totalPages": 0,
  "first": true,
  "last": true
}
```

### Authentication — `/api/auth`

| Method | Path | Role | Description |
|---|---|---|---|
| POST | `/login` | public | Exchange credentials for a token pair |
| POST | `/refresh` | public | Exchange a refresh token for a new token pair |
| GET | `/me` | any | Profile of the authenticated user |
| POST | `/change-password` | any | Change own password |

<details>
<summary>Request and response bodies</summary>

`POST /api/auth/login`

```json
{ "username": "admin", "password": "Admin@123" }
```

```json
{
  "accessToken": "eyJhbGciOiJIUzI1NiJ9...",
  "refreshToken": "eyJhbGciOiJIUzI1NiJ9...",
  "tokenType": "Bearer",
  "expiresInSeconds": 28800,
  "user": { "id": 1, "username": "admin", "fullName": "System Administrator",
            "roles": ["ADMIN", "WAREHOUSE_MANAGER", "QUALITY_INSPECTOR", "OPERATOR"] }
}
```

`POST /api/auth/change-password` — `newPassword` must be 8–72 characters and
differ from the current one.

```json
{ "currentPassword": "Admin@123", "newPassword": "N3wPassphrase!" }
```

</details>

### Lots — `/api/lots`

| Method | Path | Role | Description |
|---|---|---|---|
| GET | `/` | any | Search inventory |
| GET | `/{id}` | any | Lot detail |
| GET | `/by-code/{lotCode}` | any | Lot detail by lot code |
| GET | `/stock-summary` | any | Stock totals per commodity |
| GET | `/expiring` | any | Lots expiring within a window |
| POST | `/intake` | ADMIN, WAREHOUSE_MANAGER | Receive a delivery as a new lot |
| POST | `/{id}/transfer` | ADMIN, WAREHOUSE_MANAGER | Move a whole lot to another bin |
| POST | `/{id}/split` | ADMIN, WAREHOUSE_MANAGER | Split a quantity into a child lot |
| POST | `/{id}/adjust` | ADMIN, WAREHOUSE_MANAGER | Reconcile to a counted quantity |
| POST | `/{id}/dispose` | ADMIN, WAREHOUSE_MANAGER | Write off part or all of a lot |
| POST | `/{id}/hold` | ADMIN, WAREHOUSE_MANAGER, QUALITY_INSPECTOR | Freeze a lot |
| POST | `/{id}/release` | ADMIN, WAREHOUSE_MANAGER, QUALITY_INSPECTOR | Clear a lot for picking |

**`GET /api/lots` query parameters** — all optional.

| Parameter | Type | Description |
|---|---|---|
| `search` | string | Matches lot code or supplier name |
| `grainTypeId` | long | Filter by commodity |
| `warehouseId` | long | Filter by site |
| `storageBinId` | long | Filter by bin |
| `supplierId` | long | Filter by supplier |
| `status` | `LotStatus` | Filter by status |
| `grade` | `GrainGrade` | Filter by grade |
| `riskLevel` | `RiskLevel` | Filter by spoilage band |
| `intakeFrom` | date | Earliest intake date, `yyyy-MM-dd` |
| `intakeTo` | date | Latest intake date |
| `expiringBefore` | date | Expiry on or before this date |
| `excludeClosed` | boolean | Hide `DEPLETED` and `DISPOSED`, default `true` |
| `page`, `size`, `sort` | | Default `size=25`, `sort=intakeDate` |

`GET /api/lots/expiring` accepts `withinDays`, default `30`.
`GET /api/lots/stock-summary` accepts `warehouseId`.

<details>
<summary>Request and response bodies</summary>

`POST /api/lots/intake` — `moisturePct` and `temperatureC` are optional but
determine the expiry date; without them the commodity's flat shelf life is used.

```json
{
  "grainTypeId": 1,
  "warehouseId": 1,
  "storageBinId": 1,
  "supplierId": 1,
  "quantityKg": 50000,
  "harvestDate": "2026-07-15",
  "intakeDate": "2026-08-21",
  "moisturePct": 13.0,
  "temperatureC": 18.0,
  "notes": "Dry season crop"
}
```

Lot summary, embedded in every lot response:

```json
{
  "id": 1,
  "lotCode": "MAIZE-20260518-001",
  "grainTypeId": 1, "grainTypeCode": "MAIZE", "grainTypeName": "Maize (Corn)",
  "warehouseId": 1, "warehouseCode": "WH-CENTRAL",
  "storageBinId": 1, "storageBinCode": "SILO-A1",
  "supplierName": "Kaduna Farmers Cooperative",
  "quantityKg": 240000,
  "reservedQuantityKg": 0,
  "availableQuantityKg": 240000,
  "intakeDate": "2026-05-18",
  "expiryDate": "2027-06-27",
  "daysInStorage": 95,
  "daysUntilExpiry": 310,
  "expired": false,
  "status": "AVAILABLE",
  "grade": "A",
  "currentMoisturePct": 13,
  "currentTemperatureC": 18.5,
  "lastReadingAt": "2026-08-21T20:39:23.944782Z",
  "spoilageRiskScore": 8,
  "spoilageRiskLevel": "LOW",
  "lastAssessedAt": "2026-08-21T20:39:24.042676Z"
}
```

The detail response wraps this as `summary` and adds `receivedQuantityKg`,
`shrinkagePct`, `harvestDate`, `supplierId`, `supplierCode`, `storageBinName`,
`binAerated`, `notes`, and the audit fields.

Other operation bodies:

```jsonc
// POST /{id}/transfer
{ "toBinId": 2, "reason": "rebalancing" }

// POST /{id}/split
{ "quantityKg": 12000, "toBinId": 2, "reason": "part load" }

// POST /{id}/adjust     counted quantity, not a delta
{ "countedQuantityKg": 49500, "reason": "weighbridge recount" }

// POST /{id}/dispose
{ "quantityKg": 5000, "reason": "insect infestation beyond treatment" }

// POST /{id}/hold  and  POST /{id}/release
{ "reason": "awaiting laboratory re-test" }
```

</details>

### Condition monitoring — `/api/lots/{lotId}/readings`

| Method | Path | Role | Description |
|---|---|---|---|
| POST | `/` | ADMIN, WAREHOUSE_MANAGER, QUALITY_INSPECTOR, OPERATOR | Record a reading |
| GET | `/` | any | Reading history, newest first, paged |
| GET | `/series` | any | Readings in a window, oldest first |

`GET /series` requires `from` and `to` as ISO-8601 instants.

<details>
<summary>Request body</summary>

At least one measurement is required.

```json
{
  "moisturePct": 14.2,
  "temperatureC": 24.5,
  "humidityPct": 62.0,
  "co2Ppm": 850,
  "recordedAt": "2026-08-21T09:15:00Z",
  "source": "SENSOR",
  "sensorRef": "PROBE-SILO-A1"
}
```

| Field | Range |
|---|---|
| `moisturePct` | 0–60 |
| `temperatureC` | −40 to 80 |
| `humidityPct` | 0–100 |

`recordedAt` defaults to now and cannot be in the future. A reading older than
the lot's most recent one is stored as history but does not overwrite the lot's
current condition.

</details>

### Quality — `/api/lots/{lotId}/inspections`

| Method | Path | Role | Description |
|---|---|---|---|
| POST | `/` | ADMIN, QUALITY_INSPECTOR | Record an inspection and grade the lot |
| GET | `/` | any | Inspection history, newest first, paged |
| GET | `/latest` | any | Most recent inspection |

<details>
<summary>Request and response bodies</summary>

```json
{
  "inspectionType": "INTAKE",
  "inspectedAt": "2026-08-21T10:00:00Z",
  "moisturePct": 13.0,
  "temperatureC": 18.0,
  "foreignMatterPct": 0.6,
  "brokenGrainsPct": 1.2,
  "insectDamagePct": 0.2,
  "mouldDamagePct": 0.1,
  "aflatoxinPpb": 2.0,
  "testWeightKgHl": 71.0,
  "assignedGrade": null,
  "overrideReason": null,
  "notes": "Weighbridge sample"
}
```

Only `moisturePct` is required. Supply `assignedGrade` with `overrideReason` to
override the computed grade.

```json
{
  "inspection": { "computedGrade": "B", "assignedGrade": "B", "overridden": false, "...": "..." },
  "limitingFactors": [
    { "criterion": "mouldDamagePct", "measured": 0.9, "limit": 0.5,
      "message": "Mould damage above tolerance" }
  ],
  "lotStatus": "AVAILABLE",
  "statusChanged": true
}
```

</details>

### Spoilage risk

| Method | Path | Role | Description |
|---|---|---|---|
| POST | `/api/lots/{lotId}/spoilage-assessments` | ADMIN, WAREHOUSE_MANAGER, QUALITY_INSPECTOR | Assess now and store the result |
| GET | `/api/lots/{lotId}/spoilage-assessments` | any | Assessment history, paged |
| GET | `/api/lots/{lotId}/spoilage-assessments/latest` | any | Most recent stored assessment |
| GET | `/api/lots/{lotId}/spoilage-assessments/preview` | any | Score without storing |
| POST | `/api/spoilage-assessments/sweep` | ADMIN, WAREHOUSE_MANAGER | Run the sweep on demand |

<details>
<summary>Response body</summary>

```json
{
  "id": 15,
  "lotId": 5,
  "lotCode": "SORGHUM-20260413-001",
  "assessedAt": "2026-08-21T20:39:24.942059Z",
  "score": 77,
  "riskLevel": "CRITICAL",
  "factors": [
    { "factor": "MOISTURE", "label": "Moisture level", "weight": 30,
      "ratio": 0.525, "points": 15.8,
      "detail": "Moisture 14.60% against a safe level of 12.50% and critical level of 16.50%" }
  ],
  "allowableStorageDays": 20,
  "recommendedAction": "Immediately: prioritise this lot for dispatch; roughly 20 days of safe storage remain at current conditions.",
  "triggeredBy": "INSPECTION"
}
```

</details>

### Stock ledger — `/api/stock`

| Method | Path | Role | Description |
|---|---|---|---|
| GET | `/movements` | any | Browse movements |
| GET | `/lots/{lotId}/movements` | any | Movement history for one lot |
| GET | `/lots/{lotId}/balance` | any | Balance as at a past instant |
| GET | `/throughput` | any | Quantity moved per movement type over a window |

| Endpoint | Parameters |
|---|---|
| `/movements` | `type` (`MovementType`), `from`, `to` (instants), paging |
| `/lots/{lotId}/balance` | `asOf` (instant, required) |
| `/throughput` | `from`, `to` (instants, required) |

`balance` returns `null` when the lot had no movements by that instant.

The ledger is read-only over HTTP. Movements are written as a side effect of the
operations that cause them.

### Dispatch — `/api/dispatch-orders`

| Method | Path | Role | Description |
|---|---|---|---|
| GET | `/` | any | List orders, `openOnly` default `true` |
| GET | `/{id}` | any | Order with its pick list |
| POST | `/` | ADMIN, WAREHOUSE_MANAGER | Create an order in `DRAFT` |
| POST | `/{id}/allocate` | ADMIN, WAREHOUSE_MANAGER | Build a pick list and reserve stock |
| POST | `/{id}/dispatch` | ADMIN, WAREHOUSE_MANAGER | Ship reserved stock |
| POST | `/{id}/release` | ADMIN, WAREHOUSE_MANAGER | Return reservations to their lots |
| POST | `/{id}/cancel` | ADMIN, WAREHOUSE_MANAGER | Cancel an order that has not shipped |
| POST | `/pick-list-preview` | any | Plan without reserving |

<details>
<summary>Request and response bodies</summary>

```jsonc
// POST /api/dispatch-orders
{
  "grainTypeId": 1,
  "warehouseId": 1,              // optional, null allows any site
  "customerName": "Northern Millers Ltd",
  "requestedQuantityKg": 60000,
  "pickingStrategy": "FEFO",     // default FEFO
  "minimumGrade": "C",           // optional, must be A, B, or C
  "requiredBy": "2026-08-31"
}

// POST /api/dispatch-orders/pick-list-preview
{
  "grainTypeId": 1,
  "warehouseId": null,
  "quantityKg": 60000,
  "strategy": "FEFO",
  "minimumGrade": "C",
  "includeExpired": false
}

// POST /api/dispatch-orders/{id}/dispatch
// Omit the body, or send an empty object, to ship everything reserved.
{
  "lines": [ { "allocationId": 7, "quantityKg": 25000 } ],
  "occurredAt": "2026-08-21T16:00:00Z"
}

// POST /api/dispatch-orders/{id}/release  and  /cancel
{ "reason": "customer deferred delivery" }
```

Allocation response:

```json
{
  "order": {
    "order": { "orderCode": "DO-20260821-001", "status": "ALLOCATED", "...": "..." },
    "allocations": [
      { "id": 7, "pickSequence": 1, "lotId": 2, "lotCode": "MAIZE-20260821-001",
        "storageBinCode": "SILO-A2", "grade": "C",
        "intakeDate": "2026-08-21", "expiryDate": "2026-09-06",
        "allocatedQuantityKg": 50000.000, "dispatchedQuantityKg": 0.000,
        "outstandingQuantityKg": 50000.000, "status": "RESERVED" }
    ]
  },
  "allocatedKg": 60000.000,
  "shortfallKg": 0.000,
  "lotsPicked": 2,
  "fullyAllocated": true
}
```

</details>

### Catalog

| Method | Path | Role | Description |
|---|---|---|---|
| GET | `/api/warehouses` | any | List warehouses, `activeOnly` default `true` |
| GET | `/api/warehouses/{id}` | any | One warehouse |
| POST | `/api/warehouses` | ADMIN | Create |
| PUT | `/api/warehouses/{id}` | ADMIN | Update |
| GET | `/api/grain-types` | any | List with thresholds, `activeOnly` default `true` |
| GET | `/api/grain-types/{id}` | any | One grain type |
| POST | `/api/grain-types` | ADMIN | Create |
| PUT | `/api/grain-types/{id}` | ADMIN | Update |
| GET | `/api/storage-bins` | any | List with utilisation, optional `warehouseId` |
| GET | `/api/storage-bins/{id}` | any | One bin |
| POST | `/api/storage-bins` | ADMIN, WAREHOUSE_MANAGER | Create |
| PUT | `/api/storage-bins/{id}` | ADMIN, WAREHOUSE_MANAGER | Update |
| PUT | `/api/storage-bins/{id}/status` | ADMIN, WAREHOUSE_MANAGER | Change status, `status` query parameter |
| GET | `/api/suppliers` | any | List or search, `search` parameter, paged |
| GET | `/api/suppliers/{id}` | any | One supplier |
| POST | `/api/suppliers` | ADMIN, WAREHOUSE_MANAGER | Create |
| PUT | `/api/suppliers/{id}` | ADMIN, WAREHOUSE_MANAGER | Update |

Constraints enforced on write:

- `critical_moisture_pct` must exceed `safe_moisture_pct`, and
  `critical_temperature_c` must exceed `safe_temperature_c`.
- A bin's capacity cannot be reduced below its current occupancy.
- A bin holding grain cannot be set to `MAINTENANCE` or `DECOMMISSIONED`.
- Codes are unique: warehouse, grain type, and supplier globally; bin code per
  warehouse.

Changing a grain type's thresholds affects grading and risk scoring from the
next evaluation onward. Stored assessments are not recalculated.

### Dashboard — `/api/dashboard`

`GET /api/dashboard`, optional `warehouseId`.

Response from a freshly seeded `dev` database:

```json
{
  "totalLots": 8,
  "totalQuantityKg": 1215000,
  "reservedQuantityKg": 0,
  "availableQuantityKg": 1215000,
  "stockByCommodity": [
    { "grainTypeId": 1, "grainTypeCode": "MAIZE", "grainTypeName": "Maize (Corn)",
      "lotCount": 3, "totalQuantityKg": 445000, "availableQuantityKg": 445000 },
    { "grainTypeId": 3, "grainTypeCode": "PADDY", "grainTypeName": "Paddy Rice",
      "lotCount": 1, "totalQuantityKg": 180000, "availableQuantityKg": 180000 }
  ],
  "risk": {
    "bands": [
      { "level": "LOW",      "lotCount": 3, "quantityKg": 670000 },
      { "level": "MODERATE", "lotCount": 1, "quantityKg": 180000 },
      { "level": "HIGH",     "lotCount": 2, "quantityKg": 230000 },
      { "level": "CRITICAL", "lotCount": 2, "quantityKg": 135000 }
    ],
    "unassessedLots": 0,
    "unassessedQuantityKg": 0,
    "needsActionLots": 4,
    "needsActionQuantityKg": 365000
  },
  "expiry": {
    "expiredLots": 2, "expiredQuantityKg": 250000,
    "urgentWindowDays": 7, "expiringUrgentLots": 1, "expiringUrgentQuantityKg": 70000,
    "planningWindowDays": 30, "expiringPlanningLots": 1, "expiringPlanningQuantityKg": 70000
  },
  "bins": {
    "binCount": 11,
    "totalCapacityKg": 4480000,
    "occupiedKg": 1215000,
    "freeCapacityKg": 3265000,
    "utilisationPct": 27.12,
    "nearlyFullBinCodes": []
  }
}
```

`stockByCommodity` is abbreviated above; the full response carries one entry per
commodity holding stock.

All four risk bands are always present, including empty ones.
`nearlyFullBinCodes` lists bins at 90% utilisation or above. Expiry counts cover
`AVAILABLE` lots only, so a rejected lot past its date is not included.

---

## Error handling

Every non-2xx response uses one body shape. `violations` is present only for
validation failures.

```json
{
  "timestamp": "2026-08-21T14:55:50Z",
  "status": 409,
  "error": "Conflict",
  "message": "Lot MAIZE-20260821-001 has 15000 kg available but 25000 kg was requested",
  "path": "/api/dispatch-orders/3/allocate",
  "violations": [
    { "field": "quantityKg", "message": "quantityKg must be positive" }
  ]
}
```

| Status | Meaning | Raised by |
|---|---|---|
| `400` | Malformed or invalid request | Bean validation, unparseable body, bad parameter type |
| `401` | Missing, invalid, or expired token | Authentication filter, bad credentials |
| `403` | Authenticated but not permitted | Role check |
| `404` | Record does not exist | `ResourceNotFoundException` |
| `409` | Rejected by a domain rule | `BusinessRuleException`, `InsufficientStockException`, `DuplicateResourceException`, optimistic lock conflict, data integrity violation |
| `500` | Unhandled error | Logged with a stack trace; the response carries no internal detail |

Login failures return a uniform message regardless of whether the username
exists.

---

## Database schema

Managed by Flyway from `backend/src/main/resources/db/migration`. Hibernate runs
with `ddl-auto: validate`, so a schema that has drifted from the entities fails
at startup.

| Migration | Contents |
|---|---|
| `V1__baseline_schema.sql` | All tables, constraints, and indexes |
| `V2__reference_data.sql` | Users, roles, grain types, warehouses, bins, suppliers |

### Tables

| Table | Purpose |
|---|---|
| `users`, `user_roles` | Authentication and role assignment |
| `warehouses` | Sites |
| `storage_bins` | Silos, flat stores, bunkers, bag stacks; capacity and occupancy |
| `grain_types` | Commodities and their safe/critical thresholds |
| `suppliers` | Goods sources |
| `grain_lots` | The lot aggregate |
| `condition_readings` | Moisture, temperature, humidity, CO2 time series |
| `quality_inspections` | Measurements, computed and assigned grades |
| `spoilage_assessments` | Score, risk band, JSON factor breakdown |
| `stock_movements` | Append-only quantity ledger |
| `dispatch_orders` | Customer orders |
| `dispatch_allocations` | Pick list lines |

### Indexes supporting the picking strategies

```sql
CREATE INDEX ix_grain_lots_fifo ON grain_lots (grain_type_id, status, intake_date, id);
CREATE INDEX ix_grain_lots_fefo ON grain_lots (grain_type_id, status, expiry_date, id);
CREATE INDEX ix_grain_lots_risk ON grain_lots (spoilage_risk_level, spoilage_risk_score);
```

### Concurrency controls

| Mechanism | Applies to |
|---|---|
| `@Version` optimistic locking | `grain_lots`, `dispatch_orders` |
| `SELECT … FOR UPDATE` | Lot rows during any quantity change; bin rows during occupancy changes; candidate lots during allocation; order rows during allocation and dispatch |

An optimistic lock conflict surfaces as `409` with a message asking the caller
to reload and retry.

### Modifying migrations

Flyway records a checksum for each applied migration. Editing a migration that
has already run causes validation to fail on the next start. Add a new
`V{n}__description.sql` instead; recreate the schema only in development.

---

## Reference data

### Grain types

Moisture and temperature in percent and degrees Celsius.

| Code | Name | Safe moisture | Critical moisture | Safe temp | Critical temp | Max aflatoxin (ppb) | Shelf life (days) | Test weight (kg/hl) |
|---|---|---|---|---|---|---|---|---|
| `MAIZE` | Maize (Corn) | 13.50 | 18.00 | 20.00 | 30.00 | 10.00 | 270 | 72.00 |
| `WHEAT` | Wheat | 12.50 | 16.00 | 20.00 | 30.00 | 10.00 | 365 | 78.00 |
| `PADDY` | Paddy Rice | 13.00 | 17.00 | 20.00 | 30.00 | 10.00 | 300 | 58.00 |
| `SORGHUM` | Sorghum | 12.50 | 16.50 | 20.00 | 30.00 | 10.00 | 300 | 72.00 |
| `SOYBEAN` | Soybean | 12.00 | 15.00 | 18.00 | 28.00 | 10.00 | 240 | 74.00 |
| `MILLET` | Pearl Millet | 12.00 | 16.00 | 20.00 | 30.00 | 10.00 | 300 | 68.00 |
| `BARLEY` | Barley | 12.50 | 16.00 | 20.00 | 30.00 | 10.00 | 330 | 65.00 |

These are working defaults. Tune them to the operation's own contract standards.

### Warehouses and bins

| Warehouse | Bin | Type | Capacity (kg) | Aerated |
|---|---|---|---|---|
| `WH-CENTRAL` | `SILO-A1` | SILO | 500,000 | yes |
| `WH-CENTRAL` | `SILO-A2` | SILO | 500,000 | yes |
| `WH-CENTRAL` | `SILO-A3` | SILO | 500,000 | yes |
| `WH-CENTRAL` | `SILO-A4` | SILO | 350,000 | no |
| `WH-CENTRAL` | `FS-01` | FLAT_STORE | 800,000 | no |
| `WH-CENTRAL` | `BK-01` | BUNKER | 250,000 | no |
| `WH-CENTRAL` | `QR-01` | BAG_STACK | 100,000 | no |
| `WH-NORTH` | `SILO-N1` | SILO | 400,000 | yes |
| `WH-NORTH` | `SILO-N2` | SILO | 400,000 | yes |
| `WH-NORTH` | `FS-N1` | FLAT_STORE | 600,000 | no |
| `WH-NORTH` | `QR-N1` | BAG_STACK | 80,000 | no |

Five suppliers, `SUP-001` through `SUP-005`, are also seeded.

### Sample data

Under the `dev` profile, `DemoDataSeeder` creates eight lots on first start,
plus one open dispatch order. It runs only when the database contains no lots,
so restarts do not duplicate it. Set `app.demo-data.enabled=false` to disable.

Seeding calls the same services the API uses, so the sample lots have complete
ledger histories and bin occupancy that matches their contents.

The set spans the range the risk model distinguishes:

| Lot | Bin | Condition | Expected outcome |
|---|---|---|---|
| Maize | `SILO-A1` | dry, aerated silo | Grade A, `LOW` |
| Wheat | `SILO-A2` | dry, held 210 days | Grade A, `LOW` |
| Soybean | `SILO-N1` | clean recent intake | Grade A, `LOW` |
| Paddy | `SILO-A3` | slightly damp | Grade C, `MODERATE` |
| Millet | `FS-N1` | drifting upward | Grade C, `HIGH` |
| Maize | `FS-01` | moisture climbing since intake | Grade C, `HIGH` |
| Sorghum | `BK-01` | open bunker, warm | Grade C, `CRITICAL` |
| Maize | `QR-01` | over critical moisture and aflatoxin ceiling | `REJECT`, `ON_HOLD`, `CRITICAL` |

---

## Testing

```bash
cd backend
./mvnw test
```

| Suite | Count | Requires MySQL |
|---|---|---|
| `SpoilageRiskEngineTest` | 23 | no |
| `GradingServiceTest` | 13 | no |
| `GrainWmsIntegrationTest` | 29 | yes |

The engines take flat value objects and an explicit clock, so their tests run
without Spring or a database.

Integration tests need a `grain_wms_test` database:

```sql
CREATE DATABASE grain_wms_test CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
GRANT ALL PRIVILEGES ON grain_wms_test.* TO 'grain_app'@'localhost';
```

The schema is built by the same Flyway migrations the application uses. Each
test runs in a transaction that is rolled back afterwards, so the only starting
state is the seeded reference data. Connection settings come from
`backend/src/test/resources/application-test.yml` and honour the same `DB_*`
environment variables, plus `TEST_DB_NAME`.

Integration coverage:

| Area | Verified |
|---|---|
| Intake | Quarantine status, ledger entry, bin occupancy, lot code format, condition-based expiry, capacity limit, future-date rejection |
| Grading | Release on pass, hold on reject, refusal to release a rejected lot, refusal to override past a hard limit, expiry revision |
| FIFO/FEFO | Ordering under each strategy, minimum grade filter, exclusion of quarantined stock, shortfall reporting |
| Allocation and dispatch | Reservation without movement, no double-counting across orders, ledger and occupancy on dispatch, depletion, release, cancel restrictions |
| Corrections | Transfer occupancy, split traceability, shrinkage recording, adjustment below reservations, disposal |
| Monitoring | Reading updates risk, back-dated reading does not overwrite current condition, empty reading rejected |

---

## Project structure

```
backend/
├── pom.xml
├── mvnw, mvnw.cmd
└── src/
    ├── main/
    │   ├── java/com/warehouse/grain/
    │   │   ├── catalog/      warehouses, storage bins, grain types, suppliers
    │   │   ├── common/       base entities, exceptions, error handling, pagination
    │   │   ├── condition/    moisture and temperature readings
    │   │   ├── config/       security, CORS, OpenAPI, auditing, demo seeding
    │   │   ├── dashboard/    aggregated figures
    │   │   ├── dispatch/     orders, pick list planner, allocation, shipping
    │   │   ├── lot/          the lot aggregate and its lifecycle operations
    │   │   ├── quality/      inspections and the grading rules engine
    │   │   ├── security/     JWT, users, roles
    │   │   ├── spoilage/     risk engine, assessments, scheduled sweep
    │   │   └── stock/        the movement ledger
    │   └── resources/
    │       ├── application.yml
    │       └── db/migration/
    └── test/
        ├── java/com/warehouse/grain/
        └── resources/application-test.yml
```

Each domain package follows the same layout: `domain` (entities and
enumerations), `repository`, `service`, `web` (controllers and DTOs).

### Key classes

| Class | Responsibility |
|---|---|
| `StockLedgerService` | Sole writer of lot quantities and bin occupancy |
| `LotService` | Intake, transfer, split, adjustment, disposal, status changes |
| `GradingService` | Measurements to grade, with limiting factors |
| `SpoilageRiskEngine` | 0–100 score, factor breakdown, allowable storage time |
| `SpoilageAssessmentService` | Assembles model input, stores results, runs the sweep |
| `PickListPlanner` | FIFO and FEFO candidate ordering |
| `DispatchService` | Orders, allocation, dispatch, release, cancellation |

### Persistence notes

- `open-in-view` is disabled. Read paths declare entity graphs; write paths
  reload through them before building a response.
- `spoilage_assessments.factors_json` is `LONGTEXT` mapped with
  `@JdbcTypeCode(SqlTypes.LONGVARCHAR)`.
- Auditing populates `created_by` and `updated_by` from the security context,
  falling back to `system` for scheduled work.

---

## Production checklist

- [ ] Rotate every seeded password.
- [ ] Set `JWT_SECRET` to a generated value of at least 32 bytes.
- [ ] Set `app.cors.allowed-origins` to the real frontend origin.
- [ ] Restrict or disable `/swagger-ui.html` and `/v3/api-docs`, which are
      currently public.
- [ ] Review `app.security.jwt.access-token-ttl`. Tokens are stateless and
      cannot be revoked before expiry.
- [ ] Tune `app.grading.tiers` to the operation's contract standards.
- [ ] Tune `app.spoilage` constants against local storage trial data. The
      shipped values are general defaults.
- [ ] Confirm the database user holds only the privileges the application
      needs; `ALL PRIVILEGES` is a development convenience.
- [ ] Set `app.demo-data.enabled=false`, or do not activate the `dev` profile.
- [ ] Configure log aggregation. Risk-band escalations and grade overrides are
      logged at `WARN`.

---

## Roadmap

The Vue 3 frontend is the next piece of work. The API is already shaped for it:

- list endpoints return a stable pagination envelope;
- derived values (available quantity, days in storage, days to expiry, bin
  utilisation, shrinkage) are computed server-side;
- `GET /api/dashboard` backs a landing screen in a single call;
- `GET /api/lots/{id}/readings/series` returns points ordered for direct use as
  a chart series;
- CORS permits a Vite dev server on `localhost:5173`.
