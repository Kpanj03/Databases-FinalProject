package com.pashaboston.app.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.pashaboston.app.support.ApiException;
import com.pashaboston.app.support.Db;

/** VIP table reservations and the bottle-service orders attached to them. */
@RestController
@RequestMapping("/api/reservations")
public class ReservationController {

    private final Db db;
    public ReservationController(Db db) { this.db = db; }

    static final String[] STATUSES = {"PENDING", "CONFIRMED", "SEATED", "COMPLETED", "CANCELLED", "NO_SHOW"};

    public record ReservationRequest(Integer guestId, Integer tableId, Integer promoterId, String reservationDate,
                                     String arrivalTime, Integer partySize, Double deposit, String status, String notes) {}
    public record StatusChange(String status) {}
    public record BottleRequest(Integer productId, Integer quantity) {}

    private static final String SELECT = """
        SELECT r.reservation_id,
               DATE_FORMAT(r.reservation_date, '%Y-%m-%d') AS reservation_date,
               TIME_FORMAT(r.arrival_time, '%H:%i') AS arrival_time,
               r.party_size, r.deposit, r.status, r.notes,
               r.guest_id, CONCAT(g.first_name, ' ', g.last_name) AS guest_name, g.phone AS guest_phone, g.vip_tier,
               r.table_id, t.table_number, t.section, t.seats, t.minimum_spend,
               v.venue_id, v.name AS venue_name,
               r.promoter_id, CONCAT(p.first_name, ' ', p.last_name) AS promoter_name,
               (SELECT COALESCE(SUM(b.quantity * b.price_each), 0)
                  FROM bottle_order b WHERE b.reservation_id = r.reservation_id) AS bottle_total
        FROM vip_reservation r
        JOIN guest g     ON g.guest_id = r.guest_id
        JOIN vip_table t ON t.table_id = r.table_id
        JOIN venue v     ON v.venue_id = t.venue_id
        LEFT JOIN employee p ON p.employee_id = r.promoter_id
        """;

    // ------------------------------ reservations ------------------------------

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(value = "date", required = false) String date,
                                          @RequestParam(value = "from", required = false) String from,
                                          @RequestParam(value = "to", required = false) String to,
                                          @RequestParam(value = "year", required = false) Integer year,
                                          @RequestParam(value = "month", required = false) Integer month,
                                          @RequestParam(value = "day", required = false) Integer day,
                                          @RequestParam(value = "venueId", required = false) Integer venueId,
                                          @RequestParam(value = "status", required = false) String status,
                                          @RequestParam(value = "guestId", required = false) Integer guestId,
                                          @RequestParam(value = "promoterId", required = false) Integer promoterId) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (date != null && !date.isBlank()) { sql.append(" AND r.reservation_date = ?"); args.add(Db.date(date, "date")); }
        if (from != null && !from.isBlank()) { sql.append(" AND r.reservation_date >= ?"); args.add(Db.date(from, "from")); }
        if (to != null && !to.isBlank())     { sql.append(" AND r.reservation_date <= ?"); args.add(Db.date(to, "to")); }
        // Partial dates: any combination of year / month / day, e.g. month=1&year=2027 = all of January 2027
        if (year != null) {
            if (year < 2000 || year > 2100) throw ApiException.badRequest("'year' must be between 2000 and 2100");
            sql.append(" AND YEAR(r.reservation_date) = ?"); args.add(year);
        }
        if (month != null) {
            if (month < 1 || month > 12) throw ApiException.badRequest("'month' must be between 1 and 12");
            sql.append(" AND MONTH(r.reservation_date) = ?"); args.add(month);
        }
        if (day != null) {
            if (day < 1 || day > 31) throw ApiException.badRequest("'day' must be between 1 and 31");
            sql.append(" AND DAYOFMONTH(r.reservation_date) = ?"); args.add(day);
        }
        if (venueId != null)    { sql.append(" AND v.venue_id = ?");    args.add(venueId); }
        if (guestId != null)    { sql.append(" AND r.guest_id = ?");    args.add(guestId); }
        if (promoterId != null) { sql.append(" AND r.promoter_id = ?"); args.add(promoterId); }
        if (status != null && !status.isBlank()) { sql.append(" AND r.status = ?"); args.add(Db.oneOf(status, "status", STATUSES)); }
        sql.append(" ORDER BY r.reservation_date DESC, r.arrival_time, v.name");
        return db.list(sql.toString(), args.toArray());
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable("id") int id) {
        Map<String, Object> r = new LinkedHashMap<>(db.one("Reservation " + id, SELECT + " WHERE r.reservation_id = ?", id));
        r.put("bottles", bottles(id));
        return r;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody ReservationRequest r) {
        Object[] v = validate(r, null);
        long id = db.insert("""
            INSERT INTO vip_reservation (guest_id, table_id, promoter_id, reservation_date, arrival_time,
                                         party_size, deposit, status, notes)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", v);
        return ResponseEntity.status(HttpStatus.CREATED).body(get((int) id));
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable("id") int id, @RequestBody ReservationRequest r) {
        get(id);
        Object[] v = validate(r, id);
        db.update("""
            UPDATE vip_reservation SET guest_id = ?, table_id = ?, promoter_id = ?, reservation_date = ?,
                   arrival_time = ?, party_size = ?, deposit = ?, status = ?, notes = ?
            WHERE reservation_id = ?""", v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], id);
        return get(id);
    }

    /** Check-in flow: PENDING -> CONFIRMED -> SEATED -> COMPLETED, or CANCELLED / NO_SHOW. */
    @PatchMapping("/{id}/status")
    public Map<String, Object> changeStatus(@PathVariable("id") int id, @RequestBody StatusChange body) {
        String status = Db.oneOf(body.status(), "status", STATUSES);
        db.mustUpdate("Reservation " + id, "UPDATE vip_reservation SET status = ? WHERE reservation_id = ?", status, id);
        return get(id);
    }

    /** Deleting a reservation puts any ordered bottles back into the venue's inventory. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") int id) {
        int venueId = venueOf(id);
        db.inTransaction(() -> {
            db.update("""
                UPDATE inventory i JOIN bottle_order b ON b.product_id = i.product_id
                SET i.qty_on_hand = i.qty_on_hand + b.quantity
                WHERE b.reservation_id = ? AND i.venue_id = ?""", id, venueId);
            db.update("DELETE FROM vip_reservation WHERE reservation_id = ?", id);
            return null;
        });
        return ResponseEntity.noContent().build();
    }

    // ------------------------------ bottle service ------------------------------

    @GetMapping("/{id}/bottles")
    public List<Map<String, Object>> bottles(@PathVariable("id") int id) {
        return db.list("""
            SELECT b.product_id, p.name AS product, p.category, b.quantity, b.price_each,
                   b.quantity * b.price_each AS line_total
            FROM bottle_order b JOIN product p ON p.product_id = b.product_id
            WHERE b.reservation_id = ? ORDER BY line_total DESC""", id);
    }

    /**
     * Add bottles to a table. In one transaction: check stock at that venue, take the bottles
     * out of inventory, and add (or increase) the order line at the current menu price.
     */
    @PostMapping("/{id}/bottles")
    public ResponseEntity<Map<String, Object>> addBottles(@PathVariable("id") int id, @RequestBody BottleRequest body) {
        int productId = Db.required(body.productId(), "productId");
        int qty = Db.positive(body.quantity(), "quantity");
        Map<String, Object> res = db.one("Reservation " + id, """
            SELECT r.status, t.venue_id FROM vip_reservation r JOIN vip_table t ON t.table_id = r.table_id
            WHERE r.reservation_id = ?""", id);
        String status = (String) res.get("status");
        if (status.equals("CANCELLED") || status.equals("NO_SHOW"))
            throw ApiException.conflict("Can't add bottles to a " + status + " reservation");
        int venueId = ((Number) res.get("venue_id")).intValue();

        db.inTransaction(() -> {
            List<Map<String, Object>> stock = db.list("""
                SELECT i.qty_on_hand, p.name, p.bottle_price FROM inventory i JOIN product p ON p.product_id = i.product_id
                WHERE i.venue_id = ? AND i.product_id = ? FOR UPDATE""", venueId, productId);
            if (stock.isEmpty()) throw ApiException.conflict("That product isn't stocked at this venue");
            int onHand = ((Number) stock.get(0).get("qty_on_hand")).intValue();
            if (onHand < qty)
                throw ApiException.conflict("Only " + onHand + " bottle(s) of " + stock.get(0).get("name") + " left at this venue");
            db.update("UPDATE inventory SET qty_on_hand = qty_on_hand - ? WHERE venue_id = ? AND product_id = ?",
                      qty, venueId, productId);
            db.update("""
                INSERT INTO bottle_order (reservation_id, product_id, quantity, price_each) VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE quantity = quantity + VALUES(quantity)""",
                id, productId, qty, stock.get(0).get("bottle_price"));
            return null;
        });
        return ResponseEntity.status(HttpStatus.CREATED).body(get(id));
    }

    /** Remove a bottle line (e.g. ordered by mistake) and put the bottles back into inventory. */
    @DeleteMapping("/{id}/bottles/{productId}")
    public Map<String, Object> removeBottles(@PathVariable("id") int id, @PathVariable("productId") int productId) {
        int venueId = venueOf(id);
        db.inTransaction(() -> {
            Map<String, Object> line = db.one("Bottle order", """
                SELECT quantity FROM bottle_order WHERE reservation_id = ? AND product_id = ? FOR UPDATE""", id, productId);
            db.update("UPDATE inventory SET qty_on_hand = qty_on_hand + ? WHERE venue_id = ? AND product_id = ?",
                      line.get("quantity"), venueId, productId);
            db.update("DELETE FROM bottle_order WHERE reservation_id = ? AND product_id = ?", id, productId);
            return null;
        });
        return get(id);
    }

    // ------------------------------ helpers ------------------------------

    private int venueOf(int reservationId) {
        Map<String, Object> row = db.one("Reservation " + reservationId, """
            SELECT t.venue_id FROM vip_reservation r JOIN vip_table t ON t.table_id = r.table_id
            WHERE r.reservation_id = ?""", reservationId);
        return ((Number) row.get("venue_id")).intValue();
    }

    /** Business rules for a booking; returns the column values in INSERT order. */
    private Object[] validate(ReservationRequest r, Integer selfId) {
        int guestId = Db.required(r.guestId(), "guestId");
        int tableId = Db.required(r.tableId(), "tableId");
        java.sql.Date date = Db.date(r.reservationDate(), "reservationDate");
        java.sql.Time time = Db.time(r.arrivalTime(), "arrivalTime");
        int party = Db.positive(r.partySize(), "partySize");
        String status = Db.oneOf(r.status() == null ? "PENDING" : r.status(), "status", STATUSES);
        double deposit = r.deposit() == null ? 0 : r.deposit();
        if (deposit < 0) throw ApiException.badRequest("'deposit' can't be negative");

        db.one("Guest " + guestId, "SELECT 1 FROM guest WHERE guest_id = ?", guestId);
        Map<String, Object> table = db.one("Table " + tableId,
                "SELECT venue_id, seats, table_number FROM vip_table WHERE table_id = ?", tableId);
        int seats = ((Number) table.get("seats")).intValue();
        if (party > seats)
            throw ApiException.badRequest("Table " + table.get("table_number") + " seats " + seats + ", party is " + party);

        if (r.promoterId() != null) {
            Map<String, Object> p = db.one("Employee " + r.promoterId(),
                    "SELECT role, venue_id FROM employee WHERE employee_id = ?", r.promoterId());
            if (!"PROMOTER".equals(p.get("role")))
                throw ApiException.badRequest("Employee " + r.promoterId() + " is not a promoter");
            if (((Number) p.get("venue_id")).intValue() != ((Number) table.get("venue_id")).intValue())
                throw ApiException.badRequest("That promoter works at a different venue than this table");
        }

        boolean active = !status.equals("CANCELLED") && !status.equals("NO_SHOW");
        if (active && db.exists("""
                SELECT 1 FROM vip_reservation
                WHERE table_id = ? AND reservation_date = ? AND status NOT IN ('CANCELLED','NO_SHOW')
                  AND reservation_id <> ?""", tableId, date, selfId == null ? -1 : selfId))
            throw ApiException.conflict("Table " + table.get("table_number") + " is already booked on " + date);

        return new Object[] { guestId, tableId, r.promoterId(), date, time, party, deposit, status,
                              r.notes() == null || r.notes().isBlank() ? null : r.notes().trim() };
    }
}
