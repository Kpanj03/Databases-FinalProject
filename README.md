# PASHA Boston Venue Manager

A web app for VIP table reservations with bottle service, private event inquiries, and alcohol inventory across PASHA Boston venues.
It is built with Spring Boot (REST API), MariaDB and plain JavaScript.

## Run it

Requirements: Java 17+, Maven 3.9+ (IntelliJ includes it), and MariaDB 10.6+ or MySQL 8.

```bash
# 1. Build the database and load the sample data
mysql -u root -p < db/schema.sql
mysql -u root -p < db/data.sql

# 2. Create the app's database login (or set DB_USER / DB_PASSWORD to your own)
mysql -u root -p -e "CREATE USER IF NOT EXISTS 'pasha'@'localhost' IDENTIFIED BY 'pasha123'; GRANT ALL ON pasha_boston.* TO 'pasha'@'localhost';"

# 3. Start the app
mvn spring-boot:run
```

Open http://localhost:8080 for the UI. To see raw JSON from the API, open http://localhost:8080/api/venues.

## Layout

```
db/schema.sql        CREATE TABLE statements (10 tables, 3NF)
db/data.sql          sample data (made-up people, prices and counts)
db/queries.sql       10 showcase queries (NOT EXISTS, window functions, recursive CTE, division...)
src/main/java/com/pashaboston/app/
  PashaApplication.java        Spring Boot entry point
  support/Db.java              JdbcTemplate helper + validation + transactions
  support/ApiException.java    error type -> HTTP status
  support/GlobalExceptionHandler.java  JSON errors for every failure
  web/*Controller.java         the REST endpoints (63 total)
src/main/resources/static/     front end: index.html, styles.css, app.js
```

## API at a glance

| Resource | Base path |
|---|---|
| Venues & VIP tables | `/api/venues`, `/api/tables` |
| Guests | `/api/guests` |
| Employees | `/api/employees` |
| Reservations + bottle service | `/api/reservations`, `/api/reservations/{id}/bottles` |
| Inventory | `/api/inventory` |
| Products & suppliers | `/api/products`, `/api/suppliers` |
| Private event inquiries | `/api/inquiries` |
| Reports | `/api/reports/...` |

The project report has the full endpoint reference.
