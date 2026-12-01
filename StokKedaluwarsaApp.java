import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Sistem Manajemen Stok & Kedaluwarsa (tanpa login) - Java Swing.
 * Jalankan: javac StokKedaluwarsaApp.java && java StokKedaluwarsaApp
 * Data disimpan permanen di folder "data_stok" (file TSV) pada direktori kerja.
 */
public class StokKedaluwarsaApp extends JFrame {

    // ===================== MODEL =====================
    static class Kategori {
        String kode, nama; Integer warning; // batas peringatan (hari)
        Kategori(String k, String n, Integer w) { kode = k; nama = n; warning = w; }
    }
    static class Item {
        String id, kode, nama, satuan; double harga;
        Item(String id, String kode, String nama, String satuan, double harga) {
            this.id = id; this.kode = kode; this.nama = nama; this.satuan = satuan; this.harga = harga;
        }
    }
    static class Batch {
        String id, itemId; LocalDate masuk, expiry; double qtyAwal, qty; boolean musnah;
        long sisaHari; String status = ""; boolean locked; // dihitung oleh engine
    }
    static class Log {
        LocalDateTime waktu; String tipe, batchId, barang, catatan; double qty, rugi;
    }

    // ===================== KONSTANTA =====================
    static final Color NAVY = new Color(0x1E2A44), TEAL = new Color(0x0EA5A4), BG = new Color(0xF4F6FA);
    static final Color AMBER = new Color(0xF59E0B), RED = new Color(0xE5484D);
    static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    static final DecimalFormat NUM = new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.US));
    static final NumberFormat IDR = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("id-ID"));
    static { IDR.setMaximumFractionDigits(0); }

    // ===================== STATE =====================
    final List<Kategori> kategori = new ArrayList<>();
    final List<Item> items = new ArrayList<>();
    final List<Batch> batches = new ArrayList<>();
    final List<Log> logs = new ArrayList<>();
    static final int DEFAULT_HARI = 7; // nilai awal saat membuat kategori baru
    final Path dir = Paths.get("data_stok");
    final List<Runnable> refreshers = new ArrayList<>();
    final CardLayout cards = new CardLayout();
    final JPanel content = new JPanel(cards);
    final List<Nav> navs = new ArrayList<>();

    // ===================== KONSTRUKTOR =====================
    StokKedaluwarsaApp() {
        super("Sistem Manajemen Stok & Kedaluwarsa");
        loadAll();                 // 2. Load Data Persistence
        engine();                  // 3. Global Background Engine
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { keluar(); }
        });

        String[] names = {"Dashboard", "1. Master Item & Kategori", "2. Batch Masuk", "3. Mutasi Stok Keluar",
                "4. Batas Peringatan", "5. Peringatan & Sorting", "6. Karantina & Write-off",
                "7. Audit Trail", "8. Keluar & Auto-Save"};
        JComponent[] panels = {dashboard(), master(), batchMasuk(), mutasi(), threshold(), peringatan(),
                karantina(), audit()};

        JPanel side = new JPanel();
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setBackground(NAVY);
        JLabel brand = new JLabel("  STOK & EXPIRED");
        brand.setForeground(Color.WHITE);
        brand.setFont(brand.getFont().deriveFont(Font.BOLD, 17f));
        brand.setBorder(new EmptyBorder(18, 8, 18, 8));
        brand.setAlignmentX(0f);
        side.add(brand);
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Nav n = new Nav(names[i]);
            n.addActionListener(e -> {
                if (idx == 8) { keluar(); return; }
                show(idx);
            });
            navs.add(n);
            side.add(n);
            if (i < panels.length) content.add(panels[i], "p" + i);
        }
        side.setPreferredSize(new Dimension(240, 0));

        setLayout(new BorderLayout());
        add(side, BorderLayout.WEST);
        add(content, BorderLayout.CENTER);
        setSize(1180, 720);
        setMinimumSize(new Dimension(1000, 620));
        setLocationRelativeTo(null);
        show(0);
        refreshAll();

        // Engine berkala: menangkap pergantian hari / batch yang baru kedaluwarsa
        new javax.swing.Timer(60_000, e -> refreshAll()).start();
    }

    void show(int idx) {
        cards.show(content, "p" + idx);
        for (int i = 0; i < navs.size(); i++) { navs.get(i).on = (i == idx); navs.get(i).repaint(); }
    }

    // ===================== ENGINE: hitung sisa hari, auto-lock, smart sorting =====================
    void engine() {
        LocalDate today = LocalDate.now();
        for (Batch b : batches) {
            b.sisaHari = ChronoUnit.DAYS.between(today, b.expiry);
            Item it = item(b.itemId);
            if (b.musnah) { b.status = "DIMUSNAHKAN"; b.locked = true; }
            else if (b.qty <= 0) { b.status = "HABIS"; b.locked = true; }
            else if (b.sisaHari < 0) { b.status = "EXPIRED"; b.locked = true; }   // AUTO-LOCK
            else {
                b.locked = false;
                b.status = b.sisaHari <= threshold(it) ? "PERINGATAN" : "AMAN";
            }
        }
        batches.sort(Comparator.comparing((Batch b) -> b.expiry).thenComparing(b -> b.id)); // ascending
    }

    void refreshAll() { engine(); refreshers.forEach(Runnable::run); }
    void done() { saveAll(); refreshAll(); }

    int threshold(Item it) {
        Kategori k = it == null ? null : kat(it.kode);
        return k != null && k.warning != null ? k.warning : DEFAULT_HARI;
    }

    // ===================== LOOKUP & UTIL =====================
    Kategori kat(String kode) { for (Kategori k : kategori) if (k.kode.equals(kode)) return k; return null; }
    Item item(String id) { for (Item i : items) if (i.id.equals(id)) return i; return null; }
    boolean aktif(Batch b) { return !b.musnah && b.qty > 0; }
    String itemLabel(Item i) { return i.id + " - " + i.nama + " (" + i.kode + ", " + i.satuan + ")"; }
    String firstPart(Object o) { return o == null ? null : o.toString().split(" - ")[0]; }
    String clean(String s) { return s.replaceAll("[\\t\\r\\n]+", " ").trim(); }
    String fmt(double d) { return NUM.format(d); }
    void err(String m) { JOptionPane.showMessageDialog(this, m, "Peringatan", JOptionPane.WARNING_MESSAGE); }
    void info(String m) { JOptionPane.showMessageDialog(this, m, "Info", JOptionPane.INFORMATION_MESSAGE); }
    boolean ok(String m) {
        return JOptionPane.showConfirmDialog(this, m, "Konfirmasi", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION;
    }

    Double parseNum(String s) {
        try { double d = Double.parseDouble(s.trim().replace(',', '.')); return Double.isFinite(d) ? d : null; }
        catch (NumberFormatException e) { return null; }
    }
    LocalDate parseDate(String s) {
        try { return LocalDate.parse(s.trim()); } catch (DateTimeParseException e) { return null; }
    }

    void log(String tipe, Batch b, double qty, double rugi, String cat) {
        Item it = item(b.itemId);
        Log l = new Log();
        l.waktu = LocalDateTime.now(); l.tipe = tipe; l.batchId = b.id;
        l.barang = it == null ? "?" : it.nama; l.qty = qty; l.rugi = rugi; l.catatan = clean(cat);
        logs.add(l);
    }

    String genBatchId(Item it, LocalDate masuk) {
        String prefix = it.kode + "-" + masuk.format(DateTimeFormatter.BASIC_ISO_DATE) + "-";
        int max = 0;
        for (Batch b : batches) if (b.id.startsWith(prefix)) {
            try { max = Math.max(max, Integer.parseInt(b.id.substring(prefix.length()))); } catch (Exception ignored) { }
        }
        return prefix + String.format("%03d", max + 1);
    }

    String nextItemId() {
        int max = 0;
        for (Item i : items) try { max = Math.max(max, Integer.parseInt(i.id.substring(4))); } catch (Exception ignored) { }
        return String.format("ITM-%03d", max + 1);
    }

    // ===================== PERSISTENCE =====================
    String j(Object... a) { return Arrays.stream(a).map(o -> clean(String.valueOf(o))).collect(Collectors.joining("\t")); }

    void w(String f, List<String> lines) throws IOException {
        Path tmp = dir.resolve(f + ".tmp");
        Files.write(tmp, lines, StandardCharsets.UTF_8);
        Files.move(tmp, dir.resolve(f), StandardCopyOption.REPLACE_EXISTING);
    }

    void saveAll() {
        try {
            Files.createDirectories(dir);
            w("kategori.tsv", kategori.stream().map(k -> j(k.kode, k.nama, k.warning)).collect(Collectors.toList()));
            w("item.tsv", items.stream().map(i -> j(i.id, i.kode, i.nama, i.satuan, i.harga)).collect(Collectors.toList()));
            w("batch.tsv", batches.stream().map(b -> j(b.id, b.itemId, b.masuk, b.expiry, b.qtyAwal, b.qty, b.musnah)).collect(Collectors.toList()));
            w("log.tsv", logs.stream().map(l -> j(l.waktu.format(TS), l.tipe, l.batchId, l.barang, l.qty, l.rugi, l.catatan)).collect(Collectors.toList()));
        } catch (IOException e) { err("Gagal menyimpan data: " + e.getMessage()); }
    }

    List<String[]> read(String f) {
        Path p = dir.resolve(f);
        if (!Files.exists(p)) return null;
        try {
            return Files.readAllLines(p, StandardCharsets.UTF_8).stream().filter(s -> !s.isBlank())
                    .map(s -> s.split("\t", -1)).collect(Collectors.toList());
        } catch (IOException e) { err("Gagal membaca " + f + ": " + e.getMessage()); return null; }
    }

    void loadAll() {
        try {
            List<String[]> k = read("kategori.tsv");
            if (k == null) { // pertama kali jalan: kategori contoh
                kategori.add(new Kategori("MKN", "Makanan", 7));
                kategori.add(new Kategori("MNM", "Minuman", 7));
                kategori.add(new Kategori("OBT", "Obat", 14));
            } else for (String[] a : k) kategori.add(new Kategori(a[0], a[1], a[2].isEmpty() ? DEFAULT_HARI : Integer.valueOf(a[2])));
            List<String[]> it = read("item.tsv");
            if (it != null) for (String[] a : it) items.add(new Item(a[0], a[1], a[2], a[3], Double.parseDouble(a[4])));
            List<String[]> bs = read("batch.tsv");
            if (bs != null) for (String[] a : bs) {
                Batch b = new Batch();
                b.id = a[0]; b.itemId = a[1]; b.masuk = LocalDate.parse(a[2]); b.expiry = LocalDate.parse(a[3]);
                b.qtyAwal = Double.parseDouble(a[4]); b.qty = Double.parseDouble(a[5]); b.musnah = Boolean.parseBoolean(a[6]);
                batches.add(b);
            }
            List<String[]> ls = read("log.tsv");
            if (ls != null) for (String[] a : ls) {
                Log l = new Log();
                l.waktu = LocalDateTime.parse(a[0], TS); l.tipe = a[1]; l.batchId = a[2]; l.barang = a[3];
                l.qty = Double.parseDouble(a[4]); l.rugi = Double.parseDouble(a[5]); l.catatan = a.length > 6 ? a[6] : "";
                logs.add(l);
            }
        } catch (Exception e) { err("Sebagian data gagal dimuat (file rusak?): " + e); }
    }