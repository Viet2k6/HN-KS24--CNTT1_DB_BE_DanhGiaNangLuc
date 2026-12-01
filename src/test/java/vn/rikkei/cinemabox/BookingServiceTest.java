package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.rikkei.cinemabox.booking.Booking;
import vn.rikkei.cinemabox.booking.BookingRepository;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.movie.Movie;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.showtime.Room;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

@SpringBootTest
@AutoConfigureMockMvc
class BookingServiceTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Customer createCustomer(String level) {
        Customer c = new Customer();
        c.setFullName("Khách Test " + level);
        c.setEmail("test-" + UUID.randomUUID() + "@example.com");
        c.setPhone("0912345678");
        c.setMemberLevel(level);
        return customerRepository.saveAndFlush(c);
    }

    private Showtime createShowtime(long price, int availableSeats) {
        Movie m = new Movie();
        m.setTitle("Phim Test " + UUID.randomUUID());
        m.setGenre("ACTION");
        m.setDurationMin(120);
        m.setAgeRating("T13");
        m.setReleaseDate(LocalDate.of(2026, 12, 1));
        Movie savedMovie = movieRepository.saveAndFlush(m);

        Room r = new Room();
        r.setName("Room-" + UUID.randomUUID().toString().substring(0, 8));
        r.setTotalSeats(Math.max(availableSeats, 50));
        Room savedRoom = roomRepository.saveAndFlush(r);

        Showtime s = new Showtime();
        s.setMovie(savedMovie);
        s.setRoom(savedRoom);
        s.setStartTime(LocalDateTime.of(2026, 12, 10, 19, 0, 0));
        s.setPrice(price);
        s.setAvailableSeats(availableSeats);
        return showtimeRepository.saveAndFlush(s);
    }

    @Test
    void datVeThanhCong_giamGia5PhanTramChoKhachGold() throws Exception {
        Customer gold = createCustomer("GOLD");
        Customer standard = createCustomer("STANDARD");
        Showtime showtime = createShowtime(100_005L, 10);

        String goldBody = """
                { "customerId": %d, "showtimeId": %d, "quantity": 1 }
                """.formatted(gold.getId(), showtime.getId());

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(goldBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value(gold.getId()))
                .andExpect(jsonPath("$.showtimeId").value(showtime.getId()))
                .andExpect(jsonPath("$.quantity").value(1))
                .andExpect(jsonPath("$.totalAmount").value(95_004L))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").isNotEmpty());

        String stdBody = """
                { "customerId": %d, "showtimeId": %d, "quantity": 2 }
                """.formatted(standard.getId(), showtime.getId());

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(stdBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(200_010L))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        Showtime updated = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertEquals(7, updated.getAvailableSeats());
    }

    @Test
    void datVeThanhToanBiTuChoi_hoanTacDuLieu() throws Exception {
        Customer customer = createCustomer("STANDARD");
        Showtime showtime = createShowtime(300_000L, 10);

        String body = """
                { "customerId": %d, "showtimeId": %d, "quantity": 4 }
                """.formatted(customer.getId(), showtime.getId());

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));

        Showtime after = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertEquals(10, after.getAvailableSeats());

        List<Booking> confirmed = bookingRepository.findByShowtimeIdAndStatus(showtime.getId(), "CONFIRMED");
        assertTrue(confirmed.isEmpty());
    }

    @Test
    void datVeLoiDauVao_khongTonTai_vaKhongDuGhe() throws Exception {
        Customer customer = createCustomer("STANDARD");
        Showtime showtime = createShowtime(100_000L, 2);

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": %d, "showtimeId": %d, "quantity": 6 }
                                """.formatted(customer.getId(), showtime.getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 999999, "showtimeId": %d, "quantity": 1 }
                                """.formatted(showtime.getId())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": %d, "showtimeId": %d, "quantity": 3 }
                                """.formatted(customer.getId(), showtime.getId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));

        assertEquals(2, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": %d, "showtimeId": %d, "quantity": 2 }
                                """.formatted(customer.getId(), showtime.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        assertEquals(0, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());
    }

    @Test
    void huyVeConfirmed_traLaiGheVaChanHuyLanHai() throws Exception {
        Customer customer = createCustomer("STANDARD");
        Showtime showtime = createShowtime(100_000L, 10);

        MvcResult res = mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": %d, "showtimeId": %d, "quantity": 3 }
                                """.formatted(customer.getId(), showtime.getId())))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode created = objectMapper.readTree(res.getResponse().getContentAsString());
        long bookingId = created.get("id").asLong();
        assertEquals(7, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());

        mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bookingId))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertEquals(10, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());

        mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        mvc.perform(post("/api/bookings/999999/cancel"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void rangBuocCsdl_chanAvailableSeatsAm() {
        Showtime showtime = createShowtime(100_000L, 5);
        assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("UPDATE showtimes SET available_seats = -1 WHERE id = ?", showtime.getId()));
    }

    @Test
    void datVeDongThoiNhieuLuong_khongBanVuotGhe() throws Exception {
        Customer customer = createCustomer("STANDARD");
        int initialSeats = 5;
        int totalRequests = 12;
        Showtime showtime = createShowtime(100_000L, initialSeats);

        ExecutorService pool = Executors.newFixedThreadPool(totalRequests);
        CountDownLatch ready = new CountDownLatch(totalRequests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        String body = """
                { "customerId": %d, "showtimeId": %d, "quantity": 1 }
                """.formatted(customer.getId(), showtime.getId());

        for (int i = 0; i < totalRequests; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            }));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        int okCount = 0;
        int conflictCount = 0;
        for (Future<Integer> f : futures) {
            int code = f.get(30, TimeUnit.SECONDS);
            if (code == 201) {
                okCount++;
            } else if (code == 409) {
                conflictCount++;
            } else {
                fail("Mã HTTP không mong đợi: " + code);
            }
        }
        pool.shutdown();

        assertEquals(initialSeats, okCount);
        assertEquals(totalRequests - initialSeats, conflictCount);

        Showtime after = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertEquals(0, after.getAvailableSeats());

        List<Booking> confirmed = bookingRepository.findByShowtimeIdAndStatus(showtime.getId(), "CONFIRMED");
        int soldSeats = confirmed.stream().mapToInt(Booking::getQuantity).sum();
        assertEquals(initialSeats, after.getAvailableSeats() + soldSeats);
        assertTrue(confirmed.stream().allMatch(b -> b.getPaymentRef() != null && !b.getPaymentRef().isBlank()));
    }

    @Test
    void datVeDongThoiLanThanhToanLoi_duLieuVaMaTraVeDung() throws Exception {
        Customer customer = createCustomer("STANDARD");
        int initialSeats = 10;
        Showtime showtime = createShowtime(300_000L, initialSeats);

        int validRequests = 6;
        int paymentFailRequests = 4;
        int totalRequests = validRequests + paymentFailRequests;

        ExecutorService pool = Executors.newFixedThreadPool(totalRequests);
        CountDownLatch ready = new CountDownLatch(totalRequests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> validFutures = new ArrayList<>();
        List<Future<Integer>> failFutures = new ArrayList<>();

        String validBody = """
                { "customerId": %d, "showtimeId": %d, "quantity": 2 }
                """.formatted(customer.getId(), showtime.getId());
        String failBody = """
                { "customerId": %d, "showtimeId": %d, "quantity": 4 }
                """.formatted(customer.getId(), showtime.getId());

        for (int i = 0; i < validRequests; i++) {
            validFutures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(validBody))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            }));
        }
        for (int i = 0; i < paymentFailRequests; i++) {
            failFutures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(failBody))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            }));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        int validSuccess = 0;
        int validConflict = 0;
        for (Future<Integer> f : validFutures) {
            int code = f.get(30, TimeUnit.SECONDS);
            if (code == 201) {
                validSuccess++;
            } else if (code == 409) {
                validConflict++;
            } else {
                fail("Request hợp lệ nhận mã không mong đợi: " + code);
            }
        }

        for (Future<Integer> f : failFutures) {
            int code = f.get(30, TimeUnit.SECONDS);
            assertTrue(code == 402 || code == 409,
                    "Request vượt hạn mức thanh toán phải trả 402 hoặc 409, thực tế: " + code);
        }
        pool.shutdown();

        assertEquals(5, validSuccess);
        assertEquals(1, validConflict);

        Showtime after = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertEquals(0, after.getAvailableSeats());

        List<Booking> confirmed = bookingRepository.findByShowtimeIdAndStatus(showtime.getId(), "CONFIRMED");
        int soldSeats = confirmed.stream().mapToInt(Booking::getQuantity).sum();
        assertEquals(initialSeats, after.getAvailableSeats() + soldSeats);
        assertTrue(confirmed.stream().allMatch(b -> b.getPaymentRef() != null && !b.getPaymentRef().isBlank()));
    }

    @Test
    void datVeDongThoiHaiSuatChieu_khongSuatNaoBanVuot() throws Exception {
        Customer customer = createCustomer("STANDARD");
        Showtime s1 = createShowtime(100_000L, 4);
        Showtime s2 = createShowtime(100_000L, 3);

        int threadsPerShowtime = 6;
        int totalThreads = threadsPerShowtime * 2;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures1 = new ArrayList<>();
        List<Future<Integer>> futures2 = new ArrayList<>();

        String body1 = """
                { "customerId": %d, "showtimeId": %d, "quantity": 1 }
                """.formatted(customer.getId(), s1.getId());
        String body2 = """
                { "customerId": %d, "showtimeId": %d, "quantity": 1 }
                """.formatted(customer.getId(), s2.getId());

        for (int i = 0; i < threadsPerShowtime; i++) {
            futures1.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body1))
                        .andReturn().getResponse().getStatus();
            }));
            futures2.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body2))
                        .andReturn().getResponse().getStatus();
            }));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        int ok1 = 0;
        for (Future<Integer> f : futures1) {
            if (f.get(30, TimeUnit.SECONDS) == 201) ok1++;
        }
        int ok2 = 0;
        for (Future<Integer> f : futures2) {
            if (f.get(30, TimeUnit.SECONDS) == 201) ok2++;
        }
        pool.shutdown();

        assertEquals(4, ok1);
        assertEquals(3, ok2);
        assertEquals(0, showtimeRepository.findById(s1.getId()).orElseThrow().getAvailableSeats());
        assertEquals(0, showtimeRepository.findById(s2.getId()).orElseThrow().getAvailableSeats());
    }
}
