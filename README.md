<div align="center">

# 📦 Stok & Expired

### Sistem Manajemen Stok & Kedaluwarsa

**Pantau stok, kelola batch, dan hindari kerugian akibat barang kedaluwarsa, semuanya dalam satu aplikasi desktop yang ringan.**

![Java](https://img.shields.io/badge/Java-11%2B-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Swing](https://img.shields.io/badge/UI-Java%20Swing-0EA5A4?style=for-the-badge)
![Dependencies](https://img.shields.io/badge/Dependencies-None-1E2A44?style=for-the-badge)
![Storage](https://img.shields.io/badge/Storage-TSV%20Files-F59E0B?style=for-the-badge)
![License](https://img.shields.io/badge/License-MIT-E5484D?style=for-the-badge)

</div>

---

## ✨ Tentang Proyek

**Stok & Expired** adalah aplikasi desktop berbasis **Java Swing** untuk mengelola stok barang dengan fokus pada **tanggal kedaluwarsa**. Setiap kedatangan barang dicatat sebagai **batch** terpisah, sehingga sistem dapat menghitung sisa umur barang, memberi peringatan dini, mengunci batch yang sudah expired, dan mencatat kerugian saat barang dimusnahkan.

Aplikasi ini berjalan **tanpa login, tanpa database, dan tanpa library eksternal**. Cukup satu file Java, dan data tersimpan permanen secara otomatis.

---

## 🚀 Fitur Utama

| Fitur | Deskripsi |
|---|---|
| 📊 **Dashboard** | Ringkasan total item, batch aktif, jumlah peringatan, dan batch expired, plus 8 batch dengan kedaluwarsa terdekat |
| 🗂️ **Master Item & Kategori** | Kelola kategori produk (kode 2-5 huruf), data barang, satuan, dan harga beli |
| 📥 **Batch Masuk** | Catat kedatangan barang per batch dengan Batch ID otomatis, misalnya `MKN-20261201-001` |
| 📤 **Mutasi Stok Keluar** | Kurangi stok per batch dengan validasi, stok tidak bisa minus, dan mendukung prinsip **FEFO** |
| ⏰ **Batas Peringatan** | Atur batas hari peringatan **per kategori** (contoh: Makanan 7 hari, Obat 14 hari) |
| 🚨 **Peringatan & Sorting** | Daftar batch terurut berdasarkan kedaluwarsa terdekat, lengkap dengan kode warna |
| 🔒 **Karantina & Write-off** | Batch expired otomatis **terkunci**; musnahkan satu per satu atau sekaligus dan hitung kerugiannya |
| 🧾 **Audit Trail** | Riwayat seluruh aktivitas (MASUK, KELUAR, WRITE-OFF) dengan filter dan total kerugian |
| 💾 **Auto-Save** | Data tersimpan otomatis setiap perubahan dan saat aplikasi ditutup |

---

## 🧠 Cara Kerja Engine

Engine berjalan di latar belakang dan dihitung ulang **setiap 60 detik** serta setiap ada perubahan data. Dengan begitu pergantian hari langsung tertangkap tanpa perlu restart.

```
Sisa Hari = Tanggal Kedaluwarsa − Hari Ini
```

| Status | Kondisi | Warna | Bisa Dikurangi? |
|---|---|:---:|:---:|
| 🟢 **AMAN** | Sisa hari > batas peringatan kategori | Putih | ✅ |
| 🟡 **PERINGATAN** | Sisa hari ≤ batas peringatan kategori | Kuning | ✅ |
| 🔴 **EXPIRED** | Sisa hari < 0 (auto-lock) | Merah | ❌ Terkunci |
| ⚪ **HABIS** | Stok batch = 0 | Abu-abu | ❌ |
| ⚫ **DIMUSNAHKAN** | Sudah di-write-off | Abu-abu | ❌ |

Batch selalu diurutkan **ascending berdasarkan tanggal kedaluwarsa**, sehingga barang yang paling dekat expired selalu berada di paling atas.

---

## 🖥️ Menu Aplikasi

```
┌──────────────────────────────┐
│  STOK & EXPIRED              │
├──────────────────────────────┤
│  Dashboard                   │
│  1. Master Item & Kategori   │
│  2. Batch Masuk              │
│  3. Mutasi Stok Keluar       │
│  4. Batas Peringatan         │
│  5. Peringatan & Sorting     │
│  6. Karantina & Write-off    │
│  7. Audit Trail              │
│  8. Keluar & Auto-Save       │
└──────────────────────────────┘
```

> 💡 **Tip:** Tambahkan screenshot aplikasi di sini agar README makin menarik.
> Simpan gambarnya di folder `docs/` lalu tampilkan dengan `![Dashboard](docs/dashboard.png)`.

---

## ⚙️ Instalasi & Menjalankan

### Prasyarat

- **JDK 11** atau lebih baru ([unduh di sini](https://adoptium.net/))

### Langkah

```bash
# 1. Clone repository
git clone https://github.com/<username>/<nama-repo>.git
cd <nama-repo>

# 2. Compile
javac StokKedaluwarsaApp.java

# 3. Jalankan
java StokKedaluwarsaApp
```

Aplikasi akan terbuka dengan tampilan **Nimbus Look & Feel**. Pada peluncuran pertama, tiga kategori contoh dibuat otomatis: **Makanan**, **Minuman**, dan **Obat**.

---

## 💾 Penyimpanan Data

Data disimpan permanen dalam format **TSV** di folder `data_stok/` pada direktori kerja. Penulisan memakai file sementara lalu dipindahkan, sehingga file data tidak mudah rusak.

```
data_stok/
├── kategori.tsv   # Kategori & batas peringatan
├── item.tsv       # Master barang
├── batch.tsv      # Data batch & stok
└── log.tsv        # Audit trail
```

> ⚠️ Folder `data_stok/` berisi data operasional. Pertimbangkan untuk menambahkannya ke `.gitignore`.

---

## 🛠️ Teknologi

- **Java** dan **Swing** untuk antarmuka desktop
- **java.time** untuk perhitungan tanggal dan sisa hari
- **java.nio.file** untuk penyimpanan data
- **Java Stream API** untuk pengolahan data
- Tanpa framework dan tanpa dependensi eksternal

---

## 🗺️ Roadmap

- [ ] Ekspor laporan ke CSV/PDF
- [ ] Notifikasi peringatan otomatis
- [ ] Pencarian dan filter lanjutan
- [ ] Grafik tren kerugian
- [ ] Mode gelap (dark mode)

---

## 👥 Kontributor

Terima kasih kepada tim yang telah membangun proyek ini:

<table align="center">
  <tr>
    <td align="center"><b>Ibnul Jawzy</b></td>
    <td align="center"><b>Alief Aqsha</b></td>
    <td align="center"><b>M. Hanif Maulana</b></td>
    <td align="center"><b>M. Ihsan Syahni</b></td>
  </tr>
</table>

---

## 🤝 Berkontribusi

Kontribusi sangat disambut!

1. **Fork** repository ini
2. Buat branch fitur: `git checkout -b fitur/nama-fitur`
3. **Commit** perubahan: `git commit -m "Tambah fitur ..."`
4. **Push** ke branch: `git push origin fitur/nama-fitur`
5. Buka **Pull Request**

---

## 📄 Lisensi

Proyek ini dirilis di bawah lisensi **MIT**. Lihat berkas `LICENSE` untuk detailnya.

---

<div align="center">

**⭐ Jika proyek ini bermanfaat, jangan lupa beri bintang di GitHub! ⭐**

Dibuat dengan ☕ dan Java oleh tim **Ibnul Jawzy, Alief Aqsha, M. Hanif Maulana, dan M. Ihsan Syahni**

</div>
