-- =====================================================================
--  PASHA Boston Venue Management System
--  Schema for MariaDB / MySQL  (all relations in 3NF or better)
-- =====================================================================
DROP DATABASE IF EXISTS pasha_boston;
CREATE DATABASE pasha_boston CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE pasha_boston;

-- ---------------------------------------------------------------------
-- VENUE  (one row per PASHA property)
-- general_manager_id is added after EMPLOYEE exists (1:1 relationship)
-- ---------------------------------------------------------------------
CREATE TABLE venue (
    venue_id      INT AUTO_INCREMENT PRIMARY KEY,
    name          VARCHAR(60)  NOT NULL UNIQUE,
    venue_type    ENUM('NIGHTCLUB','RESTAURANT','EVENT_SPACE') NOT NULL,
    neighborhood  VARCHAR(60)  NOT NULL,
    capacity      INT          NOT NULL CHECK (capacity > 0),
    phone         VARCHAR(20)  NOT NULL,
    website       VARCHAR(100)
);

-- ---------------------------------------------------------------------
-- EMPLOYEE  (recursive supervisor relationship, many-to-one with venue)
-- ---------------------------------------------------------------------
CREATE TABLE employee (
    employee_id   INT AUTO_INCREMENT PRIMARY KEY,
    first_name    VARCHAR(40)  NOT NULL,
    last_name     VARCHAR(40)  NOT NULL,
    email         VARCHAR(100) NOT NULL UNIQUE,
    phone         VARCHAR(20)  NOT NULL,
    role          ENUM('GENERAL_MANAGER','EVENT_MANAGER','PROMOTER',
                       'VIP_HOST','BARTENDER','SECURITY') NOT NULL,
    venue_id      INT NOT NULL,
    supervisor_id INT NULL,
    hire_date     DATE NOT NULL,
    hourly_rate   DECIMAL(6,2) NOT NULL CHECK (hourly_rate >= 0),
    CONSTRAINT fk_emp_venue FOREIGN KEY (venue_id)      REFERENCES venue(venue_id),
    CONSTRAINT fk_emp_super FOREIGN KEY (supervisor_id) REFERENCES employee(employee_id)
        ON DELETE SET NULL
);

-- One-to-one: each venue has at most one general manager, and a
-- manager runs at most one venue (UNIQUE enforces the "one" on both sides).
ALTER TABLE venue
    ADD COLUMN general_manager_id INT NULL UNIQUE,
    ADD CONSTRAINT fk_venue_gm FOREIGN KEY (general_manager_id)
        REFERENCES employee(employee_id) ON DELETE SET NULL;

-- ---------------------------------------------------------------------
-- GUEST
-- ---------------------------------------------------------------------
CREATE TABLE guest (
    guest_id      INT AUTO_INCREMENT PRIMARY KEY,
    first_name    VARCHAR(40)  NOT NULL,
    last_name     VARCHAR(40)  NOT NULL,
    email         VARCHAR(100) NOT NULL UNIQUE,
    phone         VARCHAR(20)  NOT NULL,
    date_of_birth DATE         NOT NULL,
    vip_tier      ENUM('STANDARD','SILVER','GOLD','PLATINUM') NOT NULL DEFAULT 'STANDARD',
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ---------------------------------------------------------------------
-- VIP_TABLE  (weak-ish entity: identified within a venue by table_number)
-- ---------------------------------------------------------------------
CREATE TABLE vip_table (
    table_id      INT AUTO_INCREMENT PRIMARY KEY,
    venue_id      INT          NOT NULL,
    table_number  VARCHAR(10)  NOT NULL,
    section       VARCHAR(40)  NOT NULL,
    seats         INT          NOT NULL CHECK (seats > 0),
    minimum_spend DECIMAL(8,2) NOT NULL CHECK (minimum_spend >= 0),
    CONSTRAINT uq_table UNIQUE (venue_id, table_number),
    CONSTRAINT fk_table_venue FOREIGN KEY (venue_id) REFERENCES venue(venue_id)
);

-- ---------------------------------------------------------------------
-- VIP_RESERVATION  (guest books a table, optionally via a promoter)
-- venue is NOT stored here: table_id -> venue_id already (avoids a
-- transitive dependency, keeps the relation in 3NF)
-- ---------------------------------------------------------------------
CREATE TABLE vip_reservation (
    reservation_id   INT AUTO_INCREMENT PRIMARY KEY,
    guest_id         INT  NOT NULL,
    table_id         INT  NOT NULL,
    promoter_id      INT  NULL,
    reservation_date DATE NOT NULL,
    arrival_time     TIME NOT NULL,
    party_size       INT  NOT NULL CHECK (party_size > 0),
    deposit          DECIMAL(8,2) NOT NULL DEFAULT 0,
    status           ENUM('PENDING','CONFIRMED','SEATED','COMPLETED',
                          'CANCELLED','NO_SHOW') NOT NULL DEFAULT 'PENDING',
    notes            VARCHAR(255),
    created_at       TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_res_guest    FOREIGN KEY (guest_id)    REFERENCES guest(guest_id),
    CONSTRAINT fk_res_table    FOREIGN KEY (table_id)    REFERENCES vip_table(table_id),
    CONSTRAINT fk_res_promoter FOREIGN KEY (promoter_id) REFERENCES employee(employee_id)
        ON DELETE SET NULL,
    INDEX idx_res_date (reservation_date)
);

-- ---------------------------------------------------------------------
-- SUPPLIER / PRODUCT
-- ---------------------------------------------------------------------
CREATE TABLE supplier (
    supplier_id   INT AUTO_INCREMENT PRIMARY KEY,
    name          VARCHAR(80)  NOT NULL UNIQUE,
    contact_name  VARCHAR(80)  NOT NULL,
    phone         VARCHAR(20)  NOT NULL,
    email         VARCHAR(100) NOT NULL
);

CREATE TABLE product (
    product_id     INT AUTO_INCREMENT PRIMARY KEY,
    name           VARCHAR(80)  NOT NULL,
    brand          VARCHAR(60)  NOT NULL,
    category       ENUM('VODKA','TEQUILA','WHISKEY','COGNAC','RUM','GIN',
                        'CHAMPAGNE','WINE','BEER','MIXER') NOT NULL,
    bottle_size_ml INT          NOT NULL CHECK (bottle_size_ml > 0),
    unit_cost      DECIMAL(8,2) NOT NULL CHECK (unit_cost >= 0),
    bottle_price   DECIMAL(8,2) NOT NULL CHECK (bottle_price >= 0),
    supplier_id    INT NOT NULL,
    CONSTRAINT uq_product UNIQUE (name, bottle_size_ml),
    CONSTRAINT fk_prod_supplier FOREIGN KEY (supplier_id) REFERENCES supplier(supplier_id)
);

-- ---------------------------------------------------------------------
-- INVENTORY  (many-to-many VENUE <-> PRODUCT with attributes)
-- ---------------------------------------------------------------------
CREATE TABLE inventory (
    venue_id      INT NOT NULL,
    product_id    INT NOT NULL,
    qty_on_hand   INT NOT NULL CHECK (qty_on_hand >= 0),
    par_level     INT NOT NULL CHECK (par_level >= 0),
    last_counted  DATE NOT NULL,
    PRIMARY KEY (venue_id, product_id),
    CONSTRAINT fk_inv_venue   FOREIGN KEY (venue_id)   REFERENCES venue(venue_id),
    CONSTRAINT fk_inv_product FOREIGN KEY (product_id) REFERENCES product(product_id)
);

-- ---------------------------------------------------------------------
-- BOTTLE_ORDER  (many-to-many RESERVATION <-> PRODUCT, bottle service)
-- price_each is the price charged at the time of sale; it is NOT
-- derived from product.bottle_price (prices change), so it is a fact
-- about this order line and depends on the whole key.
-- ---------------------------------------------------------------------
CREATE TABLE bottle_order (
    reservation_id INT NOT NULL,
    product_id     INT NOT NULL,
    quantity       INT NOT NULL CHECK (quantity > 0),
    price_each     DECIMAL(8,2) NOT NULL CHECK (price_each >= 0),
    PRIMARY KEY (reservation_id, product_id),
    CONSTRAINT fk_bo_res     FOREIGN KEY (reservation_id) REFERENCES vip_reservation(reservation_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_bo_product FOREIGN KEY (product_id)     REFERENCES product(product_id)
);

-- ---------------------------------------------------------------------
-- EVENT_INQUIRY  (private event requests)
-- ---------------------------------------------------------------------
CREATE TABLE event_inquiry (
    inquiry_id          INT AUTO_INCREMENT PRIMARY KEY,
    guest_id            INT NOT NULL,
    venue_id            INT NOT NULL,
    assigned_manager_id INT NULL,
    event_type          ENUM('BIRTHDAY','CORPORATE','BACHELOR','BACHELORETTE',
                             'WEDDING','PRODUCT_LAUNCH','OTHER') NOT NULL,
    requested_date      DATE NOT NULL,
    headcount           INT  NOT NULL CHECK (headcount > 0),
    budget              DECIMAL(10,2) NOT NULL CHECK (budget >= 0),
    quoted_price        DECIMAL(10,2) NULL,
    status              ENUM('NEW','CONTACTED','QUOTED','BOOKED','DECLINED')
                        NOT NULL DEFAULT 'NEW',
    message             VARCHAR(500),
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_inq_guest   FOREIGN KEY (guest_id)            REFERENCES guest(guest_id),
    CONSTRAINT fk_inq_venue   FOREIGN KEY (venue_id)            REFERENCES venue(venue_id),
    CONSTRAINT fk_inq_manager FOREIGN KEY (assigned_manager_id) REFERENCES employee(employee_id)
        ON DELETE SET NULL
);
