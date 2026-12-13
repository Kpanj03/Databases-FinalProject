-- =====================================================================
--  Showcase SQL queries (each one is also exposed through a REST endpoint)
-- =====================================================================
USE pasha_boston;

-- Q1. VIP tables still AVAILABLE at a venue on a given night  (NOT EXISTS)
--     GET /api/venues/{id}/available-tables?date=2026-12-31
SELECT t.table_id, t.table_number, t.section, t.seats, t.minimum_spend
FROM vip_table t
WHERE t.venue_id = 1
  AND NOT EXISTS (SELECT 1 FROM vip_reservation r
                  WHERE r.table_id = t.table_id
                    AND r.reservation_date = '2026-12-31'
                    AND r.status NOT IN ('CANCELLED','NO_SHOW'))
ORDER BY t.minimum_spend DESC;

-- Q2. Promoter leaderboard: reservations, guests brought in and bottle revenue
--     (outer join so promoters with no bottle sales still appear)
--     GET /api/reports/promoters
--     (aggregate in derived tables first so bottle rows don't double-count party size)
SELECT e.employee_id,
       CONCAT(e.first_name,' ',e.last_name) AS promoter,
       v.name AS venue,
       COALESCE(rs.reservations,0)   AS reservations,
       COALESCE(rs.guests_brought,0) AS guests_brought,
       COALESCE(bs.bottle_revenue,0) AS bottle_revenue
FROM employee e
JOIN venue v ON v.venue_id = e.venue_id
LEFT JOIN (SELECT promoter_id, COUNT(*) AS reservations, SUM(party_size) AS guests_brought
           FROM vip_reservation WHERE status = 'COMPLETED'
           GROUP BY promoter_id) rs ON rs.promoter_id = e.employee_id
LEFT JOIN (SELECT r.promoter_id, SUM(b.quantity * b.price_each) AS bottle_revenue
           FROM vip_reservation r JOIN bottle_order b ON b.reservation_id = r.reservation_id
           WHERE r.status = 'COMPLETED'
           GROUP BY r.promoter_id) bs ON bs.promoter_id = e.employee_id
WHERE e.role = 'PROMOTER'
ORDER BY bottle_revenue DESC;

-- Q3. Products BELOW PAR at each venue, with how many to reorder and from whom
--     GET /api/inventory/low-stock
SELECT v.name AS venue, p.name AS product, i.qty_on_hand, i.par_level,
       (i.par_level - i.qty_on_hand) AS reorder_qty,
       (i.par_level - i.qty_on_hand) * p.unit_cost AS reorder_cost,
       s.name AS supplier, s.phone AS supplier_phone
FROM inventory i
JOIN venue v    ON v.venue_id = i.venue_id
JOIN product p  ON p.product_id = i.product_id
JOIN supplier s ON s.supplier_id = p.supplier_id
WHERE i.qty_on_hand < i.par_level
ORDER BY v.name, reorder_cost DESC;

-- Q4. Top-selling bottles per venue (window function RANK)
--     GET /api/reports/top-bottles
SELECT * FROM (
    SELECT v.name AS venue, p.name AS product,
           SUM(b.quantity) AS bottles_sold,
           SUM(b.quantity * b.price_each) AS revenue,
           RANK() OVER (PARTITION BY v.venue_id ORDER BY SUM(b.quantity * b.price_each) DESC) AS rnk
    FROM bottle_order b
    JOIN vip_reservation r ON r.reservation_id = b.reservation_id
    JOIN vip_table t       ON t.table_id = r.table_id
    JOIN venue v           ON v.venue_id = t.venue_id
    JOIN product p         ON p.product_id = b.product_id
    GROUP BY v.venue_id, v.name, p.product_id, p.name
) ranked
WHERE rnk <= 3
ORDER BY venue, rnk;

-- Q5. Guests who have reserved at EVERY nightclub (relational division)
--     GET /api/reports/all-club-guests
SELECT g.guest_id, g.first_name, g.last_name, g.vip_tier
FROM guest g
WHERE NOT EXISTS (
    SELECT 1 FROM venue v
    WHERE v.venue_type = 'NIGHTCLUB'
      AND NOT EXISTS (
          SELECT 1 FROM vip_reservation r
          JOIN vip_table t ON t.table_id = r.table_id
          WHERE r.guest_id = g.guest_id AND t.venue_id = v.venue_id));

-- Q6. Guest spending, only big spenders (HAVING), with the tier their spend suggests (CASE)
--     Tiers: Silver $1,000, Gold $2,500, Platinum $5,000 of completed bottle service
--     GET /api/reports/top-guests?min=1000
SELECT g.guest_id, CONCAT(g.first_name,' ',g.last_name) AS guest, g.vip_tier,
       COUNT(DISTINCT r.reservation_id) AS visits,
       SUM(b.quantity * b.price_each) AS total_spend,
       CASE WHEN SUM(b.quantity * b.price_each) >= 5000 THEN 'PLATINUM'
            WHEN SUM(b.quantity * b.price_each) >= 2500 THEN 'GOLD'
            WHEN SUM(b.quantity * b.price_each) >= 1000 THEN 'SILVER'
            ELSE 'STANDARD' END AS suggested_tier
FROM guest g
JOIN vip_reservation r ON r.guest_id = g.guest_id
JOIN bottle_order b    ON b.reservation_id = r.reservation_id
WHERE r.status = 'COMPLETED'
GROUP BY g.guest_id, guest, g.vip_tier
HAVING total_spend >= 1000
ORDER BY total_spend DESC;

-- Q7. Reservations that did NOT meet the table minimum (compare to a column of another table)
--     GET /api/reports/under-minimum
SELECT r.reservation_id, r.reservation_date, v.name AS venue, t.table_number,
       t.minimum_spend, COALESCE(SUM(b.quantity * b.price_each),0) AS spent
FROM vip_reservation r
JOIN vip_table t ON t.table_id = r.table_id
JOIN venue v     ON v.venue_id = t.venue_id
LEFT JOIN bottle_order b ON b.reservation_id = r.reservation_id
WHERE r.status = 'COMPLETED'
GROUP BY r.reservation_id, r.reservation_date, v.name, t.table_number, t.minimum_spend
HAVING spent < t.minimum_spend;

-- Q8. Event pipeline per venue: inquiries by status and booked value
--     GET /api/reports/event-pipeline
SELECT v.name AS venue,
       COALESCE(SUM(i.status = 'NEW'),0)       AS new_inquiries,
       COALESCE(SUM(i.status = 'CONTACTED'),0) AS contacted,
       COALESCE(SUM(i.status = 'QUOTED'),0)    AS quoted,
       COALESCE(SUM(i.status = 'BOOKED'),0)    AS booked,
       COALESCE(SUM(CASE WHEN i.status = 'BOOKED' THEN i.quoted_price END),0) AS booked_value
FROM venue v
LEFT JOIN event_inquiry i ON i.venue_id = v.venue_id
GROUP BY v.venue_id, v.name
ORDER BY booked_value DESC;

-- Q9. Staff org chart (recursive CTE over the supervisor relationship)
--     GET /api/employees/{id}/team
WITH RECURSIVE team AS (
    SELECT employee_id, first_name, last_name, role, supervisor_id, 0 AS lvl
    FROM employee WHERE employee_id = 1
    UNION ALL
    SELECT e.employee_id, e.first_name, e.last_name, e.role, e.supervisor_id, t.lvl + 1
    FROM employee e JOIN team t ON e.supervisor_id = t.employee_id
)
SELECT * FROM team ORDER BY lvl, role;

-- Q10. Nightly bottle-service revenue vs. inventory cost (gross margin by venue)
--      GET /api/reports/margin
SELECT v.name AS venue,
       SUM(b.quantity * b.price_each) AS revenue,
       SUM(b.quantity * p.unit_cost)  AS cost,
       ROUND(100 * (1 - SUM(b.quantity * p.unit_cost) / SUM(b.quantity * b.price_each)), 1) AS margin_pct
FROM bottle_order b
JOIN product p         ON p.product_id = b.product_id
JOIN vip_reservation r ON r.reservation_id = b.reservation_id
JOIN vip_table t       ON t.table_id = r.table_id
JOIN venue v           ON v.venue_id = t.venue_id
GROUP BY v.venue_id, v.name;
