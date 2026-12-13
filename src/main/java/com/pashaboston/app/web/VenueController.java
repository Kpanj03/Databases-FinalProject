package com.pashaboston.app.web;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.pashaboston.app.support.ApiException;
import com.pashaboston.app.support.Db;

/** Venues and the VIP tables inside them. */
@RestController
@RequestMapping("/api")
public class VenueController {

    private final Db db;
    public VenueController(Db db) { this.db = db; }

    private static final String VENUE_SELECT = """
        SELECT v.venue_id, v.name, v.venue_type, v.neighborhood, v.capacity, v.phone, v.website,
               v.general_manager_id,
               CONCAT(e.first_name, ' ', e.last_name) AS general_manager,
               (SELECT COUNT(*) FROM vip_table t WHERE t.venue_id = v.venue_id) AS vip_tables,
               (SELECT COUNT(*) FROM employee s WHERE s.venue_id = v.venue_id)  AS staff
        FROM venue v
        LEFT JOIN employee e ON e.employee_id = v.general_manager_id
        """;

    public record VenueUpdate(String name, String venueType, String neighborhood, Integer capacity,
                              String phone, String website, Integer generalManagerId) {}

    public record TableRequest(Integer venueId, String tableNumber, String section,
                               Integer seats, Double minimumSpend) {}

    // ------------------------------ venues ------------------------------

    @GetMapping("/venues")
    public List<Map<String, Object>> venues(@RequestParam(value = "type", required = false) String type) {
        if (type == null) return db.list(VENUE_SELECT + " ORDER BY v.venue_id");
        return db.list(VENUE_SELECT + " WHERE v.venue_type = ? ORDER BY v.venue_id", type.toUpperCase());
    }

    @GetMapping("/venues/{id}")
    public Map<String, Object> venue(@PathVariable("id") int id) {
        return db.one("Venue " + id, VENUE_SELECT + " WHERE v.venue_id = ?", id);
    }

    @PutMapping("/venues/{id}")
    public Map<String, Object> updateVenue(@PathVariable("id") int id, @RequestBody VenueUpdate r) {
        String type = Db.oneOf(r.venueType(), "venueType", "NIGHTCLUB", "RESTAURANT", "EVENT_SPACE");
        if (r.generalManagerId() != null) {
            Map<String, Object> gm = db.one("Employee " + r.generalManagerId(),
                    "SELECT role, venue_id FROM employee WHERE employee_id = ?", r.generalManagerId());
            if (!"GENERAL_MANAGER".equals(gm.get("role")))
                throw ApiException.badRequest("The general manager must be an employee with role GENERAL_MANAGER");
        }
        db.mustUpdate("Venue " + id, """
            UPDATE venue SET name = ?, venue_type = ?, neighborhood = ?, capacity = ?, phone = ?,
                             website = ?, general_manager_id = ?
            WHERE venue_id = ?""",
            Db.required(r.name(), "name"), type, Db.required(r.neighborhood(), "neighborhood"),
            Db.positive(r.capacity(), "capacity"), Db.required(r.phone(), "phone"), r.website(),
            r.generalManagerId(), id);
        return venue(id);
    }

    // ------------------------------ VIP tables ------------------------------

    private static final String TABLE_SELECT = """
        SELECT t.table_id, t.venue_id, v.name AS venue_name, t.table_number, t.section, t.seats, t.minimum_spend
        FROM vip_table t JOIN venue v ON v.venue_id = t.venue_id
        """;

    @GetMapping("/tables")
    public List<Map<String, Object>> tables(@RequestParam(value = "venueId", required = false) Integer venueId) {
        if (venueId == null) return db.list(TABLE_SELECT + " ORDER BY t.venue_id, t.table_number");
        return db.list(TABLE_SELECT + " WHERE t.venue_id = ? ORDER BY t.table_number", venueId);
    }

    @GetMapping("/venues/{id}/tables")
    public List<Map<String, Object>> venueTables(@PathVariable("id") int id) {
        venue(id);
        return tables(id);
    }

    /** Showcase query Q1: tables with no active reservation on the given night (NOT EXISTS). */
    @GetMapping("/venues/{id}/available-tables")
    public List<Map<String, Object>> availableTables(@PathVariable("id") int id,
                                                     @RequestParam("date") String date,
                                                     @RequestParam(value = "partySize", required = false) Integer partySize) {
        venue(id);
        return db.list(TABLE_SELECT + """
            WHERE t.venue_id = ?
              AND t.seats >= ?
              AND NOT EXISTS (SELECT 1 FROM vip_reservation r
                              WHERE r.table_id = t.table_id
                                AND r.reservation_date = ?
                                AND r.status NOT IN ('CANCELLED','NO_SHOW'))
            ORDER BY t.minimum_spend DESC""",
            id, partySize == null ? 1 : partySize, Db.date(date, "date"));
    }

    @GetMapping("/tables/{id}")
    public Map<String, Object> table(@PathVariable("id") int id) {
        return db.one("Table " + id, TABLE_SELECT + " WHERE t.table_id = ?", id);
    }

    @PostMapping("/tables")
    public ResponseEntity<Map<String, Object>> createTable(@RequestBody TableRequest r) {
        long id = db.insert("""
            INSERT INTO vip_table (venue_id, table_number, section, seats, minimum_spend)
            VALUES (?, ?, ?, ?, ?)""",
            Db.required(r.venueId(), "venueId"), Db.required(r.tableNumber(), "tableNumber"),
            Db.required(r.section(), "section"), Db.positive(r.seats(), "seats"),
            Db.required(r.minimumSpend(), "minimumSpend"));
        return ResponseEntity.status(HttpStatus.CREATED).body(table((int) id));
    }

    @PutMapping("/tables/{id}")
    public Map<String, Object> updateTable(@PathVariable("id") int id, @RequestBody TableRequest r) {
        db.mustUpdate("Table " + id, """
            UPDATE vip_table SET venue_id = ?, table_number = ?, section = ?, seats = ?, minimum_spend = ?
            WHERE table_id = ?""",
            Db.required(r.venueId(), "venueId"), Db.required(r.tableNumber(), "tableNumber"),
            Db.required(r.section(), "section"), Db.positive(r.seats(), "seats"),
            Db.required(r.minimumSpend(), "minimumSpend"), id);
        return table(id);
    }

    @DeleteMapping("/tables/{id}")
    public ResponseEntity<Void> deleteTable(@PathVariable("id") int id) {
        db.mustUpdate("Table " + id, "DELETE FROM vip_table WHERE table_id = ?", id);
        return ResponseEntity.noContent().build();
    }
}
