-- =====================================================================
-- Reference data required for the system to function in any environment.
-- Demo/sample lots live separately under db/demo (dev profile only).
-- =====================================================================

-- ---------------------------------------------------------------------
-- Users. Passwords are BCrypt(cost 10).
--   admin     / Admin@123
--   manager   / Manager@123
--   inspector / Inspector@123
--   operator  / Operator@123
-- These are bootstrap credentials: rotate them before any real deployment.
-- ---------------------------------------------------------------------
INSERT INTO users (username, email, password_hash, full_name, enabled, created_at, updated_at) VALUES
    ('admin',     'admin@grainwms.local',     '$2a$10$cKAEGGl9/XaJrIyobFeaA.f5ZGxEfXx0w1WtRHFk2NlpmqFBm8jAq', 'System Administrator', TRUE, NOW(6), NOW(6)),
    ('manager',   'manager@grainwms.local',   '$2a$10$S95watugJ9sdpXfelJgmV.x0ZS77uu/5pqm6N.MwrfXW3JN1sKFXO', 'Warehouse Manager',    TRUE, NOW(6), NOW(6)),
    ('inspector', 'inspector@grainwms.local', '$2a$10$/.Zt6KKQQYq/aJPvsZk9dOl8lRUYZg2twx83ybPxROIAM88iTUbrq', 'Quality Inspector',    TRUE, NOW(6), NOW(6)),
    ('operator',  'operator@grainwms.local',  '$2a$10$WpfvDY9wD6alSC4xz4dOTeajLrYpmue/TaZIY5Ts02sYRMcLI/C/6', 'Warehouse Operator',   TRUE, NOW(6), NOW(6));

INSERT INTO user_roles (user_id, role)
SELECT id, 'ADMIN'             FROM users WHERE username = 'admin';
INSERT INTO user_roles (user_id, role)
SELECT id, 'WAREHOUSE_MANAGER' FROM users WHERE username IN ('admin', 'manager');
INSERT INTO user_roles (user_id, role)
SELECT id, 'QUALITY_INSPECTOR' FROM users WHERE username IN ('admin', 'inspector');
INSERT INTO user_roles (user_id, role)
SELECT id, 'OPERATOR'          FROM users WHERE username IN ('admin', 'manager', 'inspector', 'operator');

-- ---------------------------------------------------------------------
-- Grain types.
-- safe_moisture_pct is the long-term safe storage moisture for the
-- commodity; critical_moisture_pct is the level above which the lot must be
-- dried before binning. Temperatures follow the same safe/critical split.
-- ---------------------------------------------------------------------
INSERT INTO grain_types
    (code, name, safe_moisture_pct, critical_moisture_pct, safe_temperature_c, critical_temperature_c,
     max_aflatoxin_ppb, default_shelf_life_days, test_weight_kg_hl, active, created_at, updated_at) VALUES
    ('MAIZE',   'Maize (Corn)',   13.50, 18.00, 20.00, 30.00, 10.00, 270, 72.00, TRUE, NOW(6), NOW(6)),
    ('WHEAT',   'Wheat',          12.50, 16.00, 20.00, 30.00, 10.00, 365, 78.00, TRUE, NOW(6), NOW(6)),
    ('PADDY',   'Paddy Rice',     13.00, 17.00, 20.00, 30.00, 10.00, 300, 58.00, TRUE, NOW(6), NOW(6)),
    ('SORGHUM', 'Sorghum',        12.50, 16.50, 20.00, 30.00, 10.00, 300, 72.00, TRUE, NOW(6), NOW(6)),
    ('SOYBEAN', 'Soybean',        12.00, 15.00, 18.00, 28.00, 10.00, 240, 74.00, TRUE, NOW(6), NOW(6)),
    ('MILLET',  'Pearl Millet',   12.00, 16.00, 20.00, 30.00, 10.00, 300, 68.00, TRUE, NOW(6), NOW(6)),
    ('BARLEY',  'Barley',         12.50, 16.00, 20.00, 30.00, 10.00, 330, 65.00, TRUE, NOW(6), NOW(6));

-- ---------------------------------------------------------------------
-- Warehouses and storage bins
-- ---------------------------------------------------------------------
INSERT INTO warehouses (code, name, location, active, created_at, updated_at) VALUES
    ('WH-CENTRAL', 'Central Grain Terminal', 'Plot 14, Industrial Layout, Kaduna', TRUE, NOW(6), NOW(6)),
    ('WH-NORTH',   'Northern Depot',         'Km 8 Zaria Road, Kano',              TRUE, NOW(6), NOW(6));

INSERT INTO storage_bins (warehouse_id, code, name, bin_type, capacity_kg, occupied_kg, aerated, status, created_at, updated_at)
SELECT w.id, b.code, b.name, b.bin_type, b.capacity_kg, 0, b.aerated, 'AVAILABLE', NOW(6), NOW(6)
FROM warehouses w
JOIN (
    SELECT 'WH-CENTRAL' AS wh, 'SILO-A1' AS code, 'Silo A1' AS name, 'SILO'       AS bin_type, 500000.000 AS capacity_kg, TRUE  AS aerated UNION ALL
    SELECT 'WH-CENTRAL', 'SILO-A2', 'Silo A2',        'SILO',       500000.000, TRUE  UNION ALL
    SELECT 'WH-CENTRAL', 'SILO-A3', 'Silo A3',        'SILO',       500000.000, TRUE  UNION ALL
    SELECT 'WH-CENTRAL', 'SILO-A4', 'Silo A4',        'SILO',       350000.000, FALSE UNION ALL
    SELECT 'WH-CENTRAL', 'FS-01',   'Flat Store 1',   'FLAT_STORE', 800000.000, FALSE UNION ALL
    SELECT 'WH-CENTRAL', 'BK-01',   'Bunker 1',       'BUNKER',     250000.000, FALSE UNION ALL
    SELECT 'WH-CENTRAL', 'QR-01',   'Quarantine Bay', 'BAG_STACK',  100000.000, FALSE UNION ALL
    SELECT 'WH-NORTH',   'SILO-N1', 'North Silo 1',   'SILO',       400000.000, TRUE  UNION ALL
    SELECT 'WH-NORTH',   'SILO-N2', 'North Silo 2',   'SILO',       400000.000, TRUE  UNION ALL
    SELECT 'WH-NORTH',   'FS-N1',   'North Flat Store', 'FLAT_STORE', 600000.000, FALSE UNION ALL
    SELECT 'WH-NORTH',   'QR-N1',   'North Quarantine', 'BAG_STACK',  80000.000, FALSE
) b ON b.wh = w.code;

-- ---------------------------------------------------------------------
-- Suppliers
-- ---------------------------------------------------------------------
INSERT INTO suppliers (code, name, contact_person, phone, email, origin_region, active, created_at, updated_at) VALUES
    ('SUP-001', 'Kaduna Farmers Cooperative',  'Ibrahim Sule',   '+2348030001111', 'ibrahim@kfc.example',      'Kaduna',  TRUE, NOW(6), NOW(6)),
    ('SUP-002', 'Green Valley Agro Ltd',       'Ngozi Okafor',   '+2348030002222', 'ngozi@greenvalley.example','Benue',   TRUE, NOW(6), NOW(6)),
    ('SUP-003', 'Sahel Grain Traders',         'Musa Danjuma',   '+2348030003333', 'musa@sahelgrain.example',  'Kano',    TRUE, NOW(6), NOW(6)),
    ('SUP-004', 'Plateau Highland Produce',    'Deborah Yakubu', '+2348030004444', 'deborah@phproduce.example','Plateau', TRUE, NOW(6), NOW(6)),
    ('SUP-005', 'Niger Basin Commodities',     'Yusuf Aliyu',    '+2348030005555', 'yusuf@nigerbasin.example', 'Niger',   TRUE, NOW(6), NOW(6));
