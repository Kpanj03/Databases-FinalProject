package com.pashaboston.app.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.pashaboston.app.support.Db;

/** Guests: the customers who book tables and send private-event inquiries. */
@RestController
@RequestMapping("/api/guests")
public class GuestController {

    private final Db db;
    public GuestController(Db db) { this.db = db; }

    public record GuestRequest(String firstName, String lastName, String email, String phone,
                               String dateOfBirth, String vipTier) {}

    private static final String SELECT = """
        SELECT g.guest_id, g.first_name, g.last_name, g.email, g.phone,
               DATE_FORMAT(g.date_of_birth, '%Y-%m-%d') AS date_of_birth,
               TIMESTAMPDIFF(YEAR, g.date_of_birth, CURDATE()) AS age,
               g.vip_tier, DATE_FORMAT(g.created_at, '%Y-%m-%d') AS member_since,
               (SELECT COUNT(*) FROM vip_reservation r WHERE r.guest_id = g.guest_id) AS reservations,
               (SELECT COALESCE(SUM(b.quantity * b.price_each), 0)
                  FROM vip_reservation r JOIN bottle_order b ON b.reservation_id = r.reservation_id
                 WHERE r.guest_id = g.guest_id AND r.status = 'COMPLETED') AS lifetime_spend
        FROM guest g
        """;

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(value = "search", required = false) String search,
                                          @RequestParam(value = "tier", required = false) String tier) {
        String like = "%" + (search == null ? "" : search.trim()) + "%";
        if (tier != null && !tier.isBlank()) {
            return db.list(SELECT + """
                WHERE (CONCAT(g.first_name,' ',g.last_name) LIKE ? OR g.email LIKE ? OR g.phone LIKE ?)
                  AND g.vip_tier = ?
                ORDER BY g.last_name, g.first_name""", like, like, like, tier.toUpperCase());
        }
        return db.list(SELECT + """
            WHERE CONCAT(g.first_name,' ',g.last_name) LIKE ? OR g.email LIKE ? OR g.phone LIKE ?
            ORDER BY g.last_name, g.first_name""", like, like, like);
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable("id") int id) {
        return db.one("Guest " + id, SELECT + " WHERE g.guest_id = ?", id);
    }

    /** Guest profile plus every reservation and inquiry they have made. */
    @GetMapping("/{id}/history")
    public Map<String, Object> history(@PathVariable("id") int id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("guest", get(id));
        out.put("reservations", db.list("""
            SELECT r.reservation_id, DATE_FORMAT(r.reservation_date, '%Y-%m-%d') AS reservation_date,
                   v.name AS venue, t.table_number, r.party_size, r.status,
                   COALESCE(SUM(b.quantity * b.price_each), 0) AS spend
            FROM vip_reservation r
            JOIN vip_table t ON t.table_id = r.table_id
            JOIN venue v     ON v.venue_id = t.venue_id
            LEFT JOIN bottle_order b ON b.reservation_id = r.reservation_id
            WHERE r.guest_id = ?
            GROUP BY r.reservation_id, r.reservation_date, v.name, t.table_number, r.party_size, r.status
            ORDER BY r.reservation_date DESC""", id));
        out.put("inquiries", db.list("""
            SELECT i.inquiry_id, v.name AS venue, i.event_type,
                   DATE_FORMAT(i.requested_date, '%Y-%m-%d') AS requested_date, i.headcount, i.status
            FROM event_inquiry i JOIN venue v ON v.venue_id = i.venue_id
            WHERE i.guest_id = ? ORDER BY i.requested_date DESC""", id));
        return out;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody GuestRequest r) {
        long id = db.insert("""
            INSERT INTO guest (first_name, last_name, email, phone, date_of_birth, vip_tier)
            VALUES (?, ?, ?, ?, ?, ?)""", values(r));
        return ResponseEntity.status(HttpStatus.CREATED).body(get((int) id));
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable("id") int id, @RequestBody GuestRequest r) {
        Object[] v = values(r);
        db.mustUpdate("Guest " + id, """
            UPDATE guest SET first_name = ?, last_name = ?, email = ?, phone = ?, date_of_birth = ?, vip_tier = ?
            WHERE guest_id = ?""", v[0], v[1], v[2], v[3], v[4], v[5], id);
        return get(id);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") int id) {
        db.mustUpdate("Guest " + id, "DELETE FROM guest WHERE guest_id = ?", id);
        return ResponseEntity.noContent().build();
    }

    private static Object[] values(GuestRequest r) {
        java.sql.Date dob = Db.date(r.dateOfBirth(), "dateOfBirth");
        if (dob.toLocalDate().plusYears(21).isAfter(java.time.LocalDate.now()))
            throw new IllegalArgumentException("Guests must be at least 21 years old");
        String email = Db.required(r.email(), "email").trim();
        if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$"))
            throw new IllegalArgumentException("'email' is not a valid email address");
        return new Object[] {
            Db.required(r.firstName(), "firstName").trim(), Db.required(r.lastName(), "lastName").trim(),
            email, Db.required(r.phone(), "phone").trim(), dob,
            Db.oneOf(r.vipTier() == null ? "STANDARD" : r.vipTier(), "vipTier",
                     "STANDARD", "SILVER", "GOLD", "PLATINUM")
        };
    }
}
