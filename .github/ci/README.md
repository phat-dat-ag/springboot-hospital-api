# Hospital CI

`fast` và `postgres` là hai gate cho PR vào `develop`. Java 17 theo POM,
Maven 3.10.0 theo wrapper. SQL tích hợp do root sở hữu, workflow ghi đúng SHA
root đã duyệt và lấy SQL vào thư mục sibling `../db` theo cấu hình POM.

`fast` chạy OpenAPI, Patient Portal, demographics/search và token nội bộ,
debug suite mặc định bằng `bash ./mvnw -B -ntp clean verify`. Ảnh chuẩn ban đầu
Hospital `40a398cf2ced8342a03ad6eb8b1602095b20c9cf` với SQL từ root
`4a7f5cdaa991bb88b0482737abc6fc1d2fc23f5a`: 432 testcase, 268 pass, 12
assertion failures, 46 errors, 106 opt-in skips. Danh sách tên phương thức,
tham số và nguyên nhân ở `baseline.json`. Bộ so sánh chặn sai khác theo
từng testcase; lỗi Spring ApplicationContext dạng threshold được quy về
nguyên nhân gốc đã thấy trong cùng suite. Lỗi chính hiện nằm ở
`DoctorRepository` thiếu trong test context, role và mã lỗi/mẫu phản hồi của
User client, số log của invalid enum, và null contact trong request. Khi
khắc phục, xem lại và thu nhỏ danh sách qua PR.

`postgres` chạy startup, schema sạch và upgrade của Flyway cùng bốn suite
ngoại trú room, ancillary, settlement và pharmacy. Các test khác vẫn nằm trong
source; xem hướng dẫn chạy `CLINICAL_*_TESTS` của service. Đừng trỏ bất kỳ
database test nào tới schema ngoài PostgreSQL cô lập.
