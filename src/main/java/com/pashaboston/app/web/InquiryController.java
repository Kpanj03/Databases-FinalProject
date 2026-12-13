package com.pashaboston.app.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.pashaboston.app.support.ApiException;
import com.pashaboston.app.support.Db;

/** Private event inquiries: birthdays, corporate parties, buyouts... */
@RestController
@RequestMapping("/api/inquiries")
public class InquiryController {

    private final Db db;
    public InquiryController(Db db) { this.db = db; }

    static final String[] TYPES = {"BIRTHDAY", "CORPORATE", "BACHELOR", "BACHELORETTE", "WEDDING", "PRODUCT_LAUNCH", "OTHER"};
    static final String[] STATUSES = {"NEW", "CONTACTED", "QUOTED", "BOOKED", "DECLINED"};

    public record InquiryRequest(Integer guestId, Integer venueId, Integer assignedManagerId, String eventType,
                                 String requestedDate, Integer headcount, Double budget, Double quotedPrice,
                                 String status, String message) {}
    /** Used by PATCH: move the inquiry along the pipeline, optionally assigning a manager / quoting a price. */
    public record Progress(String status, Integer assignedManagerId, Double quotedPrice) {}

    private static final String SELECT = """
        SELECT i.inquiry_id, i.guest_id, CONCAT(g.first_name, ' ', g.last_name) AS guest_name,
               g.email AS guest_email, g.phone AS guest_phone,
               i.venue_id, v.name AS venue_name, v.capacity AS venue_capacity,
               i.assigned_manager_id, CONCAT(m.first_name, ' ', m.last_name) AS manager_name,
               i.event_type, DATE_FORMAT(i.requested_date, '%Y-%m-%d') AS requested_date,
               i.headcount, i.budget, i.quoted_price, i.status, i.message,
               DATE_FORMAT(i.created_at, '%Y-%m-%d %H:%i') AS created_at,
               TIMESTAMPDIFF(HOUR, i.created_at, NOW()) AS hours_open
        FROM event_inquiry i
        JOIN guest g ON g.guest_id = i.guest_id
        JOIN venue v ON v.venue_id = i.venue_id
        LEFT JOIN employee m ON m.employee_id = i.assigned_manager_id
        """;

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(value = "status", required = false) String status,
                                          @RequestParam(value = "venueId", required = false) Integer venueId,
                                          @RequestParam(value = "unanswered", required = false) Boolean unanswered) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank()) { sql.append(" AND i.status = ?"); args.add(Db.oneOf(status, "status", STATUSES)); }
        if (venueId != null) { sql.append(" AND i.venue_id = ?"); args.add(venueId); }
        // NEW for more than 48 hours = nobody has called them back yet
        if (Boolean.TRUE.equals(unanswered)) sql.append(" AND i.status = 'NEW' AND i.created_at < NOW() - INTERVAL 48 HOUR");
        sql.append(" ORDER BY FIELD(i.status,'NEW','CONTACTED','QUOTED','BOOKED','DECLINED'), i.requested_date");
        return db.list(sql.toString(), args.toArray());
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable("id") int id) {
        return db.one("Inquiry " + id, SELECT + " WHERE i.inquiry_id = ?", id);
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody InquiryRequest r) {
        Object[] v = values(r);
        long id = db.insert("""
            INSERT INTO event_inquiry (guest_id, venue_id, assigned_manager_id, event_type, requested_date,
                                       headcount, budget, quoted_price, status, message)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", v);
        return ResponseEntity.status(HttpStatus.CREATED).body(get((int) id));
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable("id") int id, @RequestBody InquiryRequest r) {
        Object[] v = values(r);
        db.mustUpdate("Inquiry " + id, """
            UPDATE event_inquiry SET guest_id = ?, venue_id = ?, assigned_manager_id = ?, event_type = ?,
                   requested_date = ?, headcount = ?, budget = ?, quoted_price = ?, status = ?, message = ?
            WHERE inquiry_id = ?""", v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], id);
        return get(id);
    }

    @PatchMapping("/{id}")
    public Map<String, Object> progress(@PathVariable("id") int id, @RequestBody Progress p) {
        Map<String, Object> cur = get(id);
        String status = p.status() == null ? (String) cur.get("status") : Db.oneOf(p.status(), "status", STATUSES);
        Integer manager = p.assignedManagerId() != null ? p.assignedManagerId()
                        : cur.get("assigned_manager_id") == null ? null : ((Number) cur.get("assigned_manager_id")).intValue();
        Object quote = p.quotedPrice() != null ? p.quotedPrice() : cur.get("quoted_price");
        if (manager != null) checkManager(manager);
        if ((status.equals("QUOTED") || status.equals("BOOKED")) && quote == null)
            throw ApiException.badRequest("Set a quotedPrice before marking the inquiry " + status);
        if (!status.equals("NEW") && !status.equals("DECLINED") && manager == null)
            throw ApiException.badRequest("Assign a manager before moving the inquiry to " + status);
        db.update("UPDATE event_inquiry SET status = ?, assigned_manager_id = ?, quoted_price = ? WHERE inquiry_id = ?",
                  status, manager, quote, id);
        return get(id);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") int id) {
        db.mustUpdate("Inquiry " + id, "DELETE FROM event_inquiry WHERE inquiry_id = ?", id);
        return ResponseEntity.noContent().build();
    }

    private void checkManager(int employeeId) {
        Map<String, Object> m = db.one("Employee " + employeeId, "SELECT role FROM employee WHERE employee_id = ?", employeeId);
        String role = (String) m.get("role");
        if (!role.equals("EVENT_MANAGER") && !role.equals("GENERAL_MANAGER"))
            throw ApiException.badRequest("Inquiries can only be assigned to an event manager or general manager");
    }

    private Object[] values(InquiryRequest r) {
        int venueId = Db.required(r.venueId(), "venueId");
        int headcount = Db.positive(r.headcount(), "headcount");
        Map<String, Object> venue = db.one("Venue " + venueId, "SELECT capacity FROM venue WHERE venue_id = ?", venueId);
        int capacity = ((Number) venue.get("capacity")).intValue();
        if (headcount > capacity)
            throw ApiException.badRequest("Headcount " + headcount + " is over this venue's capacity of " + capacity);
        double budget = Db.required(r.budget(), "budget");
        if (budget < 0) throw ApiException.badRequest("'budget' can't be negative");
        if (r.assignedManagerId() != null) checkManager(r.assignedManagerId());
        String status = Db.oneOf(r.status() == null ? "NEW" : r.status(), "status", STATUSES);
        return new Object[] {
            Db.required(r.guestId(), "guestId"), venueId, r.assignedManagerId(),
            Db.oneOf(r.eventType(), "eventType", TYPES), Db.date(r.requestedDate(), "requestedDate"),
            headcount, budget, r.quotedPrice(), status,
            r.message() == null || r.message().isBlank() ? null : r.message().trim()
        };
    }
}
