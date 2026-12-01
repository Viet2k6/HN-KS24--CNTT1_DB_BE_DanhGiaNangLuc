# Bài làm CinemaBox – Database + Backend

Họ tên: Trần Đăng Việt
Mã sinh viên: PTIT-HN-048
Lớp: CNTT1

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x] I2  - [x] I3  - [x] Endpoint GET /api/movies/{id}/showtimes
- [x] F1  - [x] F2  - [x] F3  - [x] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có): Đã chạy kiểm chứng toàn bộ truy vấn SQL trên H2 chế độ MySQL và các API bằng MockMvc trước khi chốt mốc 1.

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Em sử dụng **khóa bi quan ở mức dòng dữ liệu (Pessimistic Write Lock)** bằng annotation `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`SELECT ... FOR UPDATE`) trong `ShowtimeRepository.findByIdForUpdate(id)` kết hợp với `@Transactional` ở `BookingService.create()` và `BookingService.cancel()`. Chọn cách này vì khi nhiều request đặt vé đồng thời vào cùng một suất chiếu, cơ sở dữ liệu khóa chặt dòng `showtime` đó nên các giao dịch xếp hàng tuần tự, không bị đọc trùng `available_seats`, không bị từ chối nhầm do xung đột version (như Optimistic Lock), trong khi các suất chiếu khác nhau vẫn xử lý song song không chặn nhau. Ngoài ra em bổ sung ràng buộc `CHECK (available_seats >= 0)` ngay trong `schema.sql` làm lớp bảo vệ cuối cùng ở tầng CSDL. Đã kiểm chứng bằng các test đa luồng (`ExecutorService` + `CountDownLatch`) trong `BookingServiceTest` cho 1 suất chiếu, 2 suất chiếu song song và trường hợp lẫn request thanh toán lỗi.

### Cách bạn hoàn tác khi thanh toán lỗi

Phương thức `BookingService.create()` được gắn `@Transactional`. Sau khi khóa suất chiếu, kiểm tra đủ ghế và trừ `available_seats` (`saveAndFlush`), hệ thống mới gọi `paymentGateway.charge(customerId, totalAmount)`. Do `PaymentFailedException` kế thừa `RuntimeException`, khi cổng thanh toán từ chối (ví dụ số tiền > 1.000.000 đồng), Spring tự động **rollback toàn bộ transaction**: số ghế `available_seats` được hoàn nguyên về giá trị ban đầu, không có bản ghi `Booking` nào được lưu và khóa dòng trên `showtime` được giải phóng ngay; đồng thời `GlobalExceptionHandler` bắt `PaymentFailedException` và trả về `402 PAYMENT_FAILED` theo đúng định dạng `ApiError`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

Lớp test: `vn.rikkei.cinemabox.BookingServiceTest` (mỗi test tự tạo dữ liệu độc lập, không phụ thuộc dữ liệu mẫu `data.sql`):

1. `datVeThanhCong_giamGia5PhanTramChoKhachGold`: Kiểm tra đặt vé hợp lệ trả `201`, giảm đúng 5% làm tròn xuống tới đồng cho khách `GOLD` (vd `100.005` -> `95.004`), khách `STANDARD` giữ nguyên giá, trừ đúng `available_seats` và sinh `paymentRef`.
2. `datVeThanhToanBiTuChoi_hoanTacDuLieu`: Kiểm tra khi `totalAmount > 1.000.000`, API trả `402 PAYMENT_FAILED`, số ghế trống trong DB giữ nguyên và không có vé `CONFIRMED` nào được lưu.
3. `datVeLoiDauVao_khongTonTai_vaKhongDuGhe`: Kiểm tra validate `quantity` ngoài `1..5` (`400 VALIDATION_FAILED`), không tìm thấy khách/suất (`404 NOT_FOUND`), không đủ ghế (`409 NOT_ENOUGH_SEATS`) không đổi dữ liệu, và đặt đúng bằng số ghế còn lại thành công (`available_seats = 0`).
4. `huyVeConfirmed_traLaiGheVaChanHuyLanHai`: Kiểm tra `POST /api/bookings/{id}/cancel` chuyển trạng thái sang `CANCELLED` và hoàn lại đúng số ghế; huỷ lần 2 trả `409 INVALID_STATE`; huỷ id không tồn tại trả `404 NOT_FOUND`.
5. `rangBuocCsdl_chanAvailableSeatsAm`: Kiểm tra CSDL tự từ chối câu lệnh `UPDATE showtimes SET available_seats = -1` nhờ ràng buộc `CHECK (available_seats >= 0)` trong `schema.sql`.
6. `datVeDongThoiNhieuLuong_khongBanVuotGhe`: Bắn 12 luồng đồng thời vào suất chiếu 5 ghế -> đúng 5 luồng trả `201`, 7 luồng trả `409`, `available_seats = 0`, tổng ghế còn lại + vé `CONFIRMED` = 5 và mọi vé đều có `payment_ref`.
7. `datVeDongThoiLanThanhToanLoi_duLieuVaMaTraVeDung`: Bắn đồng thời 6 request hợp lệ (`qty=2`) và 4 request vượt hạn mức thanh toán (`qty=4`, > 1 triệu) vào suất chiếu 10 ghế -> đúng 5 request hợp lệ thành công (`201`), 1 request hợp lệ nhận `409`, các request vượt hạn mức nhận `402` hoặc `409` (không có `500`), số ghế còn lại = 0 và khớp tổng vé `CONFIRMED`.
8. `datVeDongThoiHaiSuatChieu_khongSuatNaoBanVuot`: Bắn nhiều luồng đồng thời vào 2 suất chiếu khác nhau -> cả 2 suất bán đúng bằng số ghế ban đầu, không suất nào bị âm hoặc vượt ghế.

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Cách chống bán vượt ghế khi nhiều người đặt vé cùng lúc trong Spring Boot + H2 (có gọi `FakePaymentGateway` trễ 80ms) | Gợi ý 2 phương án: (1) Optimistic Locking dùng `@Version` kèm retry hoặc (2) Pessimistic Write Lock (`SELECT ... FOR UPDATE`) trên `Showtime` trong `@Transactional` | **Giữ phương án 2 (Pessimistic Lock), bỏ phương án 1**: Với tranh chấp cao trên cùng một suất chiếu, Optimistic Lock dễ phát sinh nhiều lỗi `ObjectOptimisticLockingFailureException` phải retry phức tạp; còn Pessimistic Lock khóa từng dòng suất chiếu gọn hơn và không từ chối nhầm khi còn ghế. **Kiểm chứng:** đã chạy `datVeDongThoiNhieuLuong_khongBanVuotGhe` (12 luồng/5 ghế) và `datVeDongThoiHaiSuatChieu_khongSuatNaoBanVuot` đều pass xanh 100%. |
| 2 | Cách thiết kế API huỷ vé `POST /api/bookings/{id}/cancel` và tránh huỷ trùng 2 lần cùng lúc | Gợi ý đọc `Booking` bằng `findById`, đổi `status = CANCELLED`, cộng ghế lại cho `Showtime` | **Sửa**: Thay `findById` bằng `findByIdForUpdate` (`PESSIMISTIC_WRITE`) trên cả `Booking` và `Showtime` để tránh 2 request huỷ đồng thời hoàn ghế 2 lần hoặc xung đột với luồng đặt vé đang trừ ghế. **Kiểm chứng:** chạy `huyVeConfirmed_traLaiGheVaChanHuyLanHai` xác nhận huỷ lần 1 hoàn đúng ghế, lần 2 trả `409 INVALID_STATE`. |
| 3 | Cách viết test đồng thời với `ExecutorService` trong `@SpringBootTest` sao cho không phụ thuộc `data.sql` | Gợi ý gắn `@Transactional` lên method test để tự rollback sau khi test xong | **Bỏ `@Transactional` trên method test, sửa bằng cách tự sinh dữ liệu duy nhất bằng UUID**: Nếu gắn `@Transactional` ở method test, các luồng con trong `ExecutorService` chạy ở transaction khác sẽ không nhìn thấy dữ liệu chưa commit. Đã sửa sang lưu dữ liệu thật bằng `saveAndFlush` với email/tên phòng ngẫu nhiên (UUID) và chạy `./gradlew test` xanh toàn bộ kể cả khi chạy lặp lại nhiều lần. |
