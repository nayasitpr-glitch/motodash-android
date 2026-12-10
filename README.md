<div align="center">

# 🏍️ MotoDash

### หน้าปัดของเราเองบนจอรถมอเตอร์ไซค์ ใช้กับจอ Zontes 150X ได้

*Your own speedometer on the motorbike's dash, plus wireless Android Auto — works with the Zontes 150X. [English below](#-in-english)*

**[⬇️ ดาวน์โหลด MotoDash.apk](https://github.com/nayasitpr-glitch/motodash-android/releases/latest/download/MotoDash.apk)** · **[📖 หน้าเว็บและวิธีติดตั้ง](https://nayasitpr-glitch.github.io/motodash-android/)** · **[🐞 แจ้งปัญหา](https://github.com/nayasitpr-glitch/motodash-android/issues)**

</div>

## MotoDash คืออะไร

MotoDash เป็นแอป Android ที่ต่อกับจอรถแบบ EasyConn / Carbit (จอที่มี QR ให้สแกนเชื่อมมือถือ) ผ่าน Wi‑Fi แล้วส่งภาพขึ้นจอรถ

- **หน้าปัดของเราเอง:** ความเร็วจาก GPS, ทริป, ความเร็วสูงสุด, ความเร็วเฉลี่ย, เวลาขี่, ทิศ, ความสูง มี 10 แบบ (อนาล็อก, VFD, มินิมอล, ห้องนักบิน, LED, พิท, คลาสสิก, โฟกัส, สปอร์ต, ทัวริ่ง) โหมดกลางวัน/กลางคืน/อัตโนมัติ km/h หรือ mph และใส่รูปพื้นหลังได้ ตัวเลขไม่ทับแถบสถานะของจอรถ
- **เชื่อมต่ออัตโนมัติ:** ติดรถแล้วหน้าปัดขึ้นเอง ไม่ต้องแตะมือถือ
- **Android Auto ไร้สาย** แผนที่ บันทึกทริป ที่จอดรถ สมุดบำรุงรักษา และฟีเจอร์อื่นๆ จากแอปต้นทาง

> ไม่ใช่แอปทางการของ Zontes หรือผู้ผลิตรถรายใด การเชื่อมต่อใช้ protocol ที่ถูก reverse engineer มา อัปเดตเฟิร์มแวร์รถอาจทำให้ใช้ไม่ได้ชั่วคราว
> **ห้ามแตะมือถือขณะขี่** ตั้งค่าทุกอย่างก่อนออกรถ ความเร็วจาก GPS อาจคลาดเคลื่อน ให้ดูเรือนไมล์รถเป็นหลัก

## ติดตั้ง

1. ดาวน์โหลด **[MotoDash.apk](https://github.com/nayasitpr-glitch/motodash-android/releases/latest/download/MotoDash.apk)** (ลิงก์นี้ได้เวอร์ชันล่าสุดเสมอ)
2. เปิดไฟล์ ถ้า Android ถาม ให้ **อนุญาตติดตั้งแอปจากแหล่งที่ไม่รู้จัก** สำหรับเบราว์เซอร์หรือตัวจัดการไฟล์ ถ้า Play Protect เตือน กด **รายละเอียดเพิ่มเติม → ติดตั้งต่อไป**
3. เปิดแอป ให้สิทธิ์ตำแหน่ง, Bluetooth, อุปกรณ์ใกล้เคียง และกล้อง
4. เปิดสวิตช์รถ ให้จอรถไปที่หน้าเชื่อมมือถือ ในแอปกด **Connect** แล้วสแกน QR บนจอรถ
5. กด **หน้าปัด** เลือกแบบ แล้วกด **แสดงบนจอรถ**

เวอร์ชันถัดไปแอปจะเตือนให้อัปเดตเอง ต้องใช้ Android 10 ขึ้นไป

## ซอร์สโค้ดและเครดิต

MotoDash พัฒนาต่อจาก **[RideScreen AA](https://github.com/mgb1982/ridescreen-aa)** โดย Manel (mgb1982) ซึ่งพัฒนาต่อจาก **[OpenCfMoto](https://github.com/zanderp/open-cfmoto)** โดย Alexandru (zanderp) และชุมชน open-cfmoto ส่วนรับภาพ Android Auto มาจาก [headunit-revived](https://github.com/andreknieriem/headunit-revived)

*Based on RideScreen AA by mgb1982 and OpenCfMoto by zanderp (AGPL-3.0).*

สิ่งที่ MotoDash แก้จากต้นทางอยู่ในไฟล์ [NOTICE](NOTICE) และนโยบายความเป็นส่วนตัวอยู่ใน [PRIVACY.md](PRIVACY.md)

### Build เอง

ต้องใช้ JDK 21 และ Android SDK (platform 36.1)

```
./gradlew assembleGithubDebug
./gradlew testGithubDebugUnitTest
```

## 🇬🇧 In English

MotoDash is an Android app for EasyConn / Carbit motorbike dashes (the ones that show a QR code to pair a phone); it works with the Zontes 150X. It draws **our own speedometer** on the bike's screen (GPS speed, trip, max/average speed, ride time, heading, altitude; ten styles, day/night, km/h or mph) and opens it **automatically when the bike turns on**. It also keeps wireless Android Auto and the ride tools of the apps it is built on.

Download the latest APK: <https://github.com/nayasitpr-glitch/motodash-android/releases/latest/download/MotoDash.apk>

MotoDash is a modified version of [RideScreen AA](https://github.com/mgb1982/ridescreen-aa) by mgb1982, itself based on [OpenCfMoto](https://github.com/zanderp/open-cfmoto) by zanderp. It is not affiliated with them or with any bike maker.

## License

GNU Affero General Public License v3.0 or later — see [LICENSE](LICENSE) and [NOTICE](NOTICE). Every release's full source code is in this repository.
