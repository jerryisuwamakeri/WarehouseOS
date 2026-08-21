# Warehouse Grain Management System

Inventory management for grain warehouses. Tracks every lot from intake to
dispatch: where it is, how wet and warm it is, what grade it holds, how likely
it is to spoil, and which lots to ship first.

**Stack:** Java 17 · Spring Boot 3.5 · MySQL · Vue 3 (planned)

---

## Structure

```
backend/     Spring Boot REST API  — complete
frontend/    Vue 3 client          — not started
```

---

## Getting started

**You need:** Java 17+ and MySQL 8+. Maven is not required; use the bundled wrapper.

**1. Create the database**

```sql
CREATE DATABASE grain_wms CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'grain_app'@'localhost' IDENTIFIED BY 'grain_app_pw';
GRANT ALL PRIVILEGES ON grain_wms.* TO 'grain_app'@'localhost';
```

**2. Run it**

```bash
cd backend
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Flyway creates the tables on first start. The `dev` profile also loads eight
sample lots so there is something to look at.

**3. Log in**

```bash
curl -X POST http://localhost:8080/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"Admin@123"}'
```

Send the returned `accessToken` as `Authorization: Bearer <token>`.

| | |
|---|---|
| API | `http://localhost:8080/api` |
| **API docs (browsable)** | `http://localhost:8080/swagger-ui.html` |
| Health | `http://localhost:8080/actuator/health` |

---

## What it does

| Feature | Notes |
|---|---|
| **Inventory and stock** | Search and filter lots by commodity, site, bin, grade, status, or risk |
| **Lot tracking** | Every lot has a readable code (`MAIZE-20260821-001`) and a full movement history |
| **Moisture and temperature** | Readings recorded per lot, kept as a time series for charting |
| **Quality grading** | Lab measurements graded A / B / C / REJECT against configurable tolerances |
| **Spoilage risk** | 0–100 score per lot with a breakdown of what drove it |
| **Storage duration** | Days in store measured against how long the lot can *actually* keep |
| **FIFO / FEFO** | Pick lists built by oldest-first or earliest-expiry-first |

### Two things worth knowing

**Expiry is calculated, not guessed.** A lot's expiry date comes from its
measured moisture and temperature, not just its age. Safe storage time roughly
halves for every extra 1% of moisture, and again for every extra 5°C. So a lot
received wet today can expire before a dry lot received last season — which is
exactly what FEFO then picks up on.

**Stock can't drift.** Lot quantity, bin occupancy, and the movement ledger are
always written together in one transaction. Every kilogram that moves leaves a
ledger entry, and each entry records the resulting balance.

---

## Users

Seeded for development. **Change these before deploying.**

| Username | Password | Role |
|---|---|---|
| `admin` | `Admin@123` | Everything |
| `manager` | `Manager@123` | Intake, transfers, dispatch |
| `inspector` | `Inspector@123` | Inspections and grading |
| `operator` | `Operator@123` | Record readings, view stock |

---

## Configuration

Settings live in `backend/src/main/resources/application.yml`. Override with
environment variables:

| Variable | Default |
|---|---|
| `DB_HOST` / `DB_PORT` | `localhost` / `3306` |
| `DB_NAME` | `grain_wms` |
| `DB_USER` / `DB_PASSWORD` | `grain_app` / `grain_app_pw` |
| `SERVER_PORT` | `8080` |
| `JWT_SECRET` | development value — **set this in production** |

Grading tolerances (`app.grading`) and the spoilage model (`app.spoilage`) are
configurable too. The shipped values are reasonable defaults, not measurements
from any particular site — tune them to your own contracts and storage data.

---

## Tests

```bash
cd backend
./mvnw test
```

65 tests. The grading and spoilage engines are tested without a database; the
rest run against MySQL and need a `grain_wms_test` schema:

```sql
CREATE DATABASE grain_wms_test CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
GRANT ALL PRIVILEGES ON grain_wms_test.* TO 'grain_app'@'localhost';
```

---

## Before going live

- Change every seeded password and set a real `JWT_SECRET` (32+ bytes)
- Lock down `/swagger-ui.html` and `/v3/api-docs` — currently public
- Point `app.cors.allowed-origins` at the real frontend
- Run without the `dev` profile so sample data is not loaded
- Never edit a migration that has already been applied; add a new one instead
