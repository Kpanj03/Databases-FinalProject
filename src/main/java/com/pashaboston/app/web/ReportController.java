package com.pashaboston.app.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.*;

import com.pashaboston.app.support.Db;

/** Read-only reports. Each one is a showcase query from db/queries.sql. */
@RestController
@RequestMapping("/api/reports")
public class ReportController {

    private final Db db;
    public ReportController(Db db) { this.db = db; }

    /** Numbers for the dashboard header. */
    @GetMapping("/summary")
    public Map<String, Object> summary() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.putAll(db.list("""
            SELECT
              (SELECT COUNT(*) FROM vip_reservation
                WHERE reservation_date >= CURDATE() AND status IN ('PENDING','CONFIRMED')) AS upcoming_reservations,
              (SELECT COUNT(*) FROM vip_reservation WHERE status = 'PENDING') AS pending_reservations,
              (SELECT COUNT(*) FROM event_inquiry WHERE status = 'NEW') AS new_inquiries,
              (SELECT COUNT(*) FROM inventory WHERE qty_on_hand < par_level) AS low_stock_items,
              (SELECT COALESCE(SUM(b.quantity * b.price_each), 0)
                 FROM bottle_order b JOIN vip_reservation r ON r.reservation_id = b.reservation_id
                WHERE r.status = 'COMPLETED'
                  AND r.reservation_date >= DATE_FORMAT(CURDATE(), '%Y-%m-01')) AS bottle_revenue_this_month,
              (SELECT COALESCE(SUM(quoted_price), 0) FROM event_inquiry WHERE status = 'BOOKED') AS booked_event_value
            """).get(0));
        return m;
    }

    /** Q2: promoter leaderboard (derived tables avoid double counting). */
    @GetMapping("/promoters")
    public List<Map<String, Object>> promoters() {
        return db.list("""
            SELECT e.employee_id, CONCAT(e.first_name, ' ', e.last_name) AS promoter, v.name AS venue,
                   COALESCE(rs.reservations, 0)   AS reservations,
                   COALESCE(rs.guests_brought, 0) AS guests_brought,
                   COALESCE(bs.bottle_revenue, 0) AS bottle_revenue
            FROM employee e
            JOIN venue v ON v.venue_id = e.venue_id
            LEFT JOIN (SELECT promoter_id, COUNT(*) AS reservations, SUM(party_size) AS guests_brought
                       FROM vip_reservation WHERE status = 'COMPLETED' GROUP BY promoter_id) rs
                   ON rs.promoter_id = e.employee_id
            LEFT JOIN (SELECT r.promoter_id, SUM(b.quantity * b.price_each) AS bottle_revenue
                       FROM vip_reservation r JOIN bottle_order b ON b.reservation_id = r.reservation_id
                       WHERE r.status = 'COMPLETED' GROUP BY r.promoter_id) bs
                   ON bs.promoter_id = e.employee_id
            WHERE e.role = 'PROMOTER'
            ORDER BY bottle_revenue DESC""");
    }

    /** Q4: top 3 bottles per venue by revenue (window function). */
    @GetMapping("/top-bottles")
    public List<Map<String, Object>> topBottles(@RequestParam(value = "limit", required = false) Integer limit) {
        return db.list("""
            SELECT * FROM (
                SELECT v.name AS venue, p.name AS product, p.category,
                       SUM(b.quantity) AS bottles_sold, SUM(b.quantity * b.price_each) AS revenue,
                       RANK() OVER (PARTITION BY v.venue_id ORDER BY SUM(b.quantity * b.price_each) DESC) AS venue_rank
                FROM bottle_order b
                JOIN vip_reservation r ON r.reservation_id = b.reservation_id
                JOIN vip_table t       ON t.table_id = r.table_id
                JOIN venue v           ON v.venue_id = t.venue_id
                JOIN product p         ON p.product_id = b.product_id
                WHERE r.status <> 'CANCELLED'
                GROUP BY v.venue_id, v.name, p.product_id, p.name, p.category
            ) ranked
            WHERE venue_rank <= ?
            ORDER BY venue, venue_rank""", limit == null ? 3 : limit);
    }

    /** Q5: guests who have booked at every nightclub (relational division with double NOT EXISTS). */
    @GetMapping("/all-club-guests")
    public List<Map<String, Object>> allClubGuests() {
        return db.list("""
            SELECT g.guest_id, CONCAT(g.first_name, ' ', g.last_name) AS guest, g.vip_tier, g.email
            FROM guest g
            WHERE NOT EXISTS (
                SELECT 1 FROM venue v
                WHERE v.venue_type = 'NIGHTCLUB'
                  AND NOT EXISTS (SELECT 1 FROM vip_reservation r JOIN vip_table t ON t.table_id = r.table_id
                                  WHERE r.guest_id = g.guest_id AND t.venue_id = v.venue_id))""");
    }

    /** Q6: biggest spenders (GROUP BY + HAVING), flagged when their spend suggests a tier upgrade. */
    @GetMapping("/top-guests")
    public List<Map<String, Object>> topGuests(@RequestParam(value = "min", required = false) Double min) {
        return db.list("""
            SELECT g.guest_id, CONCAT(g.first_name, ' ', g.last_name) AS guest, g.vip_tier,
                   COUNT(DISTINCT r.reservation_id) AS visits,
                   SUM(b.quantity * b.price_each) AS total_spend,
                   CASE WHEN SUM(b.quantity * b.price_each) >= 10000 THEN 'PLATINUM'
                        WHEN SUM(b.quantity * b.price_each) >= 5000  THEN 'GOLD'
                        WHEN SUM(b.quantity * b.price_each) >= 2000  THEN 'SILVER'
                        ELSE 'STANDARD' END AS suggested_tier
            FROM guest g
            JOIN vip_reservation r ON r.guest_id = g.guest_id
            JOIN bottle_order b    ON b.reservation_id = r.reservation_id
            WHERE r.status = 'COMPLETED'
            GROUP BY g.guest_id, g.first_name, g.last_name, g.vip_tier
            HAVING total_spend >= ?
            ORDER BY total_spend DESC""", min == null ? 2000 : min);
    }

    /** Q7: completed reservations that spent less than the table minimum. */
    @GetMapping("/under-minimum")
    public List<Map<String, Object>> underMinimum() {
        return db.list("""
            SELECT r.reservation_id, DATE_FORMAT(r.reservation_date, '%Y-%m-%d') AS reservation_date,
                   v.name AS venue, t.table_number, CONCAT(g.first_name, ' ', g.last_name) AS guest,
                   t.minimum_spend, COALESCE(SUM(b.quantity * b.price_each), 0) AS spent,
                   t.minimum_spend - COALESCE(SUM(b.quantity * b.price_each), 0) AS shortfall
            FROM vip_reservation r
            JOIN vip_table t ON t.table_id = r.table_id
            JOIN venue v     ON v.venue_id = t.venue_id
            JOIN guest g     ON g.guest_id = r.guest_id
            LEFT JOIN bottle_order b ON b.reservation_id = r.reservation_id
            WHERE r.status = 'COMPLETED'
            GROUP BY r.reservation_id, r.reservation_date, v.name, t.table_number, g.first_name, g.last_name, t.minimum_spend
            HAVING spent < t.minimum_spend
            ORDER BY shortfall DESC""");
    }

    /** Q8: private-event pipeline per venue. */
    @GetMapping("/event-pipeline")
    public List<Map<String, Object>> eventPipeline() {
        return db.list("""
            SELECT v.venue_id, v.name AS venue,
                   COALESCE(SUM(i.status = 'NEW'), 0)       AS new_inquiries,
                   COALESCE(SUM(i.status = 'CONTACTED'), 0) AS contacted,
                   COALESCE(SUM(i.status = 'QUOTED'), 0)    AS quoted,
                   COALESCE(SUM(i.status = 'BOOKED'), 0)    AS booked,
                   COALESCE(SUM(i.status = 'DECLINED'), 0)  AS declined,
                   COALESCE(SUM(CASE WHEN i.status = 'BOOKED' THEN i.quoted_price END), 0) AS booked_value
            FROM venue v LEFT JOIN event_inquiry i ON i.venue_id = v.venue_id
            GROUP BY v.venue_id, v.name
            ORDER BY booked_value DESC, v.name""");
    }

    /** Q10: bottle-service revenue, cost and gross margin by venue. */
    @GetMapping("/margin")
    public List<Map<String, Object>> margin() {
        return db.list("""
            SELECT v.name AS venue,
                   SUM(b.quantity * b.price_each) AS revenue,
                   SUM(b.quantity * p.unit_cost)  AS cost,
                   ROUND(100 * (1 - SUM(b.quantity * p.unit_cost) / SUM(b.quantity * b.price_each)), 1) AS margin_pct
            FROM bottle_order b
            JOIN product p         ON p.product_id = b.product_id
            JOIN vip_reservation r ON r.reservation_id = b.reservation_id
            JOIN vip_table t       ON t.table_id = r.table_id
            JOIN venue v           ON v.venue_id = t.venue_id
            WHERE r.status = 'COMPLETED'
            GROUP BY v.venue_id, v.name
            ORDER BY revenue DESC""");
    }
}
