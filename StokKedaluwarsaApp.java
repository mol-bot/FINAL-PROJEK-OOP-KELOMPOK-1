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
    
    // ===================== KOMPONEN UI BANTU =====================
    class Nav extends JButton {
        boolean on;
        Nav(String t) {
            super(t);
            setContentAreaFilled(false); setFocusPainted(false); setBorderPainted(false); setRolloverEnabled(true);
            setForeground(Color.WHITE); setFont(getFont().deriveFont(Font.PLAIN, 14f));
            setHorizontalAlignment(LEFT); setBorder(new EmptyBorder(12, 20, 12, 10));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 46)); setAlignmentX(0f);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }
        @Override protected void paintComponent(Graphics g) {
            g.setColor(on ? TEAL : (getModel().isRollover() ? new Color(0x2C3B5C) : NAVY));
            g.fillRect(0, 0, getWidth(), getHeight());
            super.paintComponent(g);
        }
    }

    class Ren extends DefaultTableCellRenderer {
        final int sc;
        Ren(int sc) { this.sc = sc; }
        @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
            Component comp = super.getTableCellRendererComponent(t, v, sel, foc, r, c);
            if (!sel) {
                String s = sc >= 0 ? String.valueOf(t.getModel().getValueAt(r, sc)) : "";
                Color bg = Color.WHITE;
                if (s.equals("EXPIRED")) bg = new Color(0xFDE2E2);
                else if (s.equals("PERINGATAN")) bg = new Color(0xFFF3CD);
                else if (sc >= 0 && !s.equals("AMAN")) bg = new Color(0xECEEF2);
                comp.setBackground(bg); comp.setForeground(Color.BLACK);
            }
            return comp;
        }
    }

    JTable mk(String[] cols, int statusCol) {
        DefaultTableModel m = new DefaultTableModel(cols, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        JTable t = new JTable(m);
        t.setRowHeight(26); t.setFillsViewportHeight(true);
        t.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        t.getTableHeader().setReorderingAllowed(false);
        t.setGridColor(new Color(0xDDE2EA));
        t.setDefaultRenderer(Object.class, new Ren(statusCol));
        return t;
    }

    /** Tabel batch standar (dipakai Dashboard, Menu 2, 3, 5, 6). */
    class BT {
        final JTable t = mk(new String[]{"Batch ID", "Barang", "Kategori", "Tgl Masuk", "Kedaluwarsa", "Sisa Hari", "Stok", "Satuan", "Status"}, 8);
        final DefaultTableModel m = (DefaultTableModel) t.getModel();
        final List<Batch> rows = new ArrayList<>();
        final Supplier<Predicate<Batch>> filter;
        BT(Supplier<Predicate<Batch>> f) { filter = f; refreshers.add(this::reload); }
        Batch sel() { int r = t.getSelectedRow(); return r < 0 || r >= rows.size() ? null : rows.get(r); }
        void reload() {
            Batch keep = sel();
            rows.clear(); m.setRowCount(0);
            Predicate<Batch> p = filter.get();
            for (Batch b : batches) if (p.test(b)) {
                Item it = item(b.itemId);
                rows.add(b);
                m.addRow(new Object[]{b.id, it == null ? "?" : it.nama, it == null ? "?" : it.kode, b.masuk, b.expiry,
                        b.sisaHari, fmt(b.qty), it == null ? "" : it.satuan, b.status});
            }
            if (keep != null) { int i = rows.indexOf(keep); if (i >= 0) t.setRowSelectionInterval(i, i); }
        }
    }

    /** Pemilih tanggal berbentuk dropdown (tanggal - bulan - tahun). */
    class DatePick extends JPanel {
        final JComboBox<Integer> d = new JComboBox<>(), y = new JComboBox<>();
        final JComboBox<String> m = new JComboBox<>(new String[]{"Januari", "Februari", "Maret", "April", "Mei", "Juni",
                "Juli", "Agustus", "September", "Oktober", "November", "Desember"});
        boolean busy;
        DatePick(LocalDate init) {
            super(new FlowLayout(FlowLayout.LEFT, 6, 0));
            setOpaque(false);
            int y0 = LocalDate.now().getYear();
            for (int i = y0; i <= y0 + 15; i++) y.addItem(i);
            set(init);
            m.addActionListener(e -> days()); y.addActionListener(e -> days());
            add(d); add(m); add(y);
        }
        void days() {
            if (busy || y.getSelectedItem() == null) return;
            int sel = d.getSelectedItem() == null ? 1 : (Integer) d.getSelectedItem();
            int len = YearMonth.of((Integer) y.getSelectedItem(), m.getSelectedIndex() + 1).lengthOfMonth();
            busy = true;
            d.removeAllItems();
            for (int i = 1; i <= len; i++) d.addItem(i);
            d.setSelectedItem(Math.min(sel, len));
            busy = false;
        }
        LocalDate get() { return LocalDate.of((Integer) y.getSelectedItem(), m.getSelectedIndex() + 1, (Integer) d.getSelectedItem()); }
        void set(LocalDate x) {
            busy = true;
            y.setSelectedItem(x.getYear()); m.setSelectedIndex(x.getMonthValue() - 1);
            busy = false;
            days();
            d.setSelectedItem(x.getDayOfMonth());
        }
    }

    JPanel page(String title, String sub) {
        JPanel p = new JPanel(new BorderLayout(0, 12));
        p.setBackground(BG); p.setBorder(new EmptyBorder(18, 22, 18, 22));
        JPanel h = new JPanel(new GridLayout(2, 1)); h.setOpaque(false);
        JLabel a = new JLabel(title); a.setFont(a.getFont().deriveFont(Font.BOLD, 22f)); a.setForeground(NAVY);
        JLabel b = new JLabel(sub); b.setForeground(Color.GRAY);
        h.add(a); h.add(b);
        p.add(h, BorderLayout.NORTH);
        return p;
    }

    void row(JPanel p, int r, String label, JComponent c) {
        GridBagConstraints g = new GridBagConstraints();
        g.gridy = r; g.insets = new Insets(4, 4, 4, 10); g.anchor = GridBagConstraints.WEST;
        g.gridx = 0; p.add(new JLabel(label), g);
        g.gridx = 1; g.weightx = 1; g.fill = GridBagConstraints.HORIZONTAL; p.add(c, g);
    }

    JPanel west(JComponent c) { JPanel w = new JPanel(new BorderLayout()); w.setOpaque(false); w.add(c, BorderLayout.WEST); return w; }
    JPanel flow(JComponent... cs) { JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4)); p.setOpaque(false); for (JComponent c : cs) p.add(c); return p; }
    JPanel form() { JPanel f = new JPanel(new GridBagLayout()); f.setOpaque(false); return f; }

    void fillCombo(JComboBox<String> c, List<String> vals) {
        Object s = c.getSelectedItem();
        c.removeAllItems();
        vals.forEach(c::addItem);
        if (s != null && vals.contains(s.toString())) c.setSelectedItem(s);
    }

    void onChange(JTextField f, Runnable r) {
        f.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { r.run(); }
            public void removeUpdate(DocumentEvent e) { r.run(); }
            public void changedUpdate(DocumentEvent e) { r.run(); }
        });
    }

    // ===================== DASHBOARD =====================
    JComponent dashboard() {
        JPanel pg = page("Dashboard", "Ringkasan kondisi stok. Data dihitung ulang otomatis oleh engine.");
        String[] cap = {"Total Item", "Batch Aktif", "Peringatan", "Expired (Terkunci)"};
        Color[] cc = {NAVY, TEAL, AMBER, RED};
        JLabel[] val = new JLabel[4];
        JPanel grid = new JPanel(new GridLayout(1, 4, 14, 0)); grid.setOpaque(false);
        for (int i = 0; i < 4; i++) {
            JPanel c = new JPanel(new BorderLayout()); c.setBackground(Color.WHITE);
            JPanel strip = new JPanel(); strip.setBackground(cc[i]); strip.setPreferredSize(new Dimension(6, 0));
            val[i] = new JLabel("0", SwingConstants.CENTER); val[i].setFont(val[i].getFont().deriveFont(Font.BOLD, 34f)); val[i].setForeground(cc[i]);
            JLabel l = new JLabel(cap[i], SwingConstants.CENTER); l.setBorder(new EmptyBorder(0, 0, 12, 0));
            c.add(strip, BorderLayout.WEST); c.add(val[i], BorderLayout.CENTER); c.add(l, BorderLayout.SOUTH);
            c.setPreferredSize(new Dimension(0, 110));
            grid.add(c);
        }
        BT bt = new BT(() -> { int[] n = {0}; return b -> aktif(b) && n[0]++ < 8; });
        refreshers.add(() -> {
            val[0].setText("" + items.size());
            val[1].setText("" + batches.stream().filter(this::aktif).count());
            val[2].setText("" + batches.stream().filter(b -> b.status.equals("PERINGATAN")).count());
            val[3].setText("" + batches.stream().filter(b -> b.status.equals("EXPIRED")).count());
        });
        JPanel center = new JPanel(new BorderLayout(0, 12)); center.setOpaque(false);
        JLabel lt = new JLabel("8 batch dengan kedaluwarsa terdekat"); lt.setFont(lt.getFont().deriveFont(Font.BOLD, 15f));
        JPanel mid = new JPanel(new BorderLayout(0, 6)); mid.setOpaque(false);
        mid.add(lt, BorderLayout.NORTH); mid.add(new JScrollPane(bt.t), BorderLayout.CENTER);
        center.add(grid, BorderLayout.NORTH); center.add(mid, BorderLayout.CENTER);
        pg.add(center, BorderLayout.CENTER);
        return pg;
    }

    // ===================== MENU 1: MASTER ITEM & KATEGORI =====================
    JComponent master() {
        JPanel pg = page("Master Item & Kategori", "Kelola kategori produk, data barang, dan satuan.");
        JTabbedPane tp = new JTabbedPane();

        // --- Tab Kategori ---
        JTextField kk = new JTextField(8), kn = new JTextField(20), kw = new JTextField("7", 6);
        JPanel kf = form();
        row(kf, 0, "Kode (2-5 huruf, mis. MKN)", kk); row(kf, 1, "Nama Kategori", kn); row(kf, 2, "Batas peringatan (hari)", kw);
        JButton kAdd = new JButton("Tambah Kategori"), kDel = new JButton("Hapus Terpilih");
        JTable kt = mk(new String[]{"Kode", "Nama", "Batas Peringatan (hari)"}, -1);
        DefaultTableModel km = (DefaultTableModel) kt.getModel();
        kAdd.addActionListener(e -> {
            String k = kk.getText().trim().toUpperCase(), n = kn.getText().trim();
            if (!k.matches("[A-Z]{2,5}")) { err("Kode harus 2-5 huruf (A-Z)."); return; }
            if (n.isEmpty()) { err("Nama kategori wajib diisi."); return; }
            if (kat(k) != null) { err("Kode kategori sudah dipakai."); return; }
            int wd;
            try { wd = Integer.parseInt(kw.getText().trim()); if (wd < 0) throw new NumberFormatException(); }
            catch (NumberFormatException x) { err("Batas peringatan wajib diisi, bilangan bulat >= 0."); return; }
            if (!ok("Tambah kategori " + k + " - " + clean(n) + "?")) return;
            kategori.add(new Kategori(k, clean(n), wd));
            kk.setText(""); kn.setText(""); kw.setText("7");
            done();
        });
        kDel.addActionListener(e -> {
            int r = kt.getSelectedRow();
            if (r < 0) { err("Pilih kategori yang akan dihapus."); return; }
            Kategori k = kategori.get(r);
            if (items.stream().anyMatch(i -> i.kode.equals(k.kode))) { err("Kategori masih dipakai oleh item."); return; }
            if (!ok("Hapus kategori " + k.kode + " - " + k.nama + "?")) return;
            kategori.remove(r); done();
        });
        JPanel kTop = new JPanel(new BorderLayout()); kTop.setOpaque(false);
        kTop.add(west(kf), BorderLayout.NORTH); kTop.add(flow(kAdd, kDel), BorderLayout.CENTER);
        JPanel kPanel = new JPanel(new BorderLayout(0, 8)); kPanel.setBorder(new EmptyBorder(10, 10, 10, 10));
        kPanel.add(kTop, BorderLayout.NORTH); kPanel.add(new JScrollPane(kt), BorderLayout.CENTER);
        refreshers.add(() -> {
            km.setRowCount(0);
            for (Kategori k : kategori) km.addRow(new Object[]{k.kode, k.nama, k.warning});
        });

        // --- Tab Item ---
        JComboBox<String> ck = new JComboBox<>();
        JTextField in = new JTextField(22), ih = new JTextField("0", 10);
        JComboBox<String> cu = new JComboBox<>(new String[]{"pcs", "dus", "kg", "liter", "pak", "botol", "box"});
        cu.setEditable(true);
        JPanel itf = form();
        row(itf, 0, "Kategori", ck); row(itf, 1, "Nama Barang", in); row(itf, 2, "Satuan / Unit", cu); row(itf, 3, "Harga beli per satuan (Rp)", ih);
        JButton iAdd = new JButton("Tambah Item"), iDel = new JButton("Hapus Terpilih");
        JTable it = mk(new String[]{"ID", "Kategori", "Nama Barang", "Satuan", "Harga / Satuan"}, -1);
        DefaultTableModel im = (DefaultTableModel) it.getModel();
        iAdd.addActionListener(e -> {
            if (ck.getSelectedItem() == null) { err("Buat kategori terlebih dahulu."); return; }
            String kode = firstPart(ck.getSelectedItem()), n = clean(in.getText());
            String u = String.valueOf(cu.getSelectedItem()).trim();
            Double h = parseNum(ih.getText());
            if (n.isEmpty()) { err("Nama barang wajib diisi."); return; }
            if (u.isEmpty()) { err("Satuan wajib diisi."); return; }
            if (h == null || h < 0) { err("Harga harus angka >= 0."); return; }
            if (items.stream().anyMatch(i -> i.kode.equals(kode) && i.nama.equalsIgnoreCase(n))) { err("Item dengan nama itu sudah ada di kategori ini."); return; }
            if (!ok("Tambah item \"" + n + "\" (" + u + ") ke kategori " + kode + "?")) return;
            items.add(new Item(nextItemId(), kode, n, u, h));
            in.setText(""); ih.setText("0");
            done();
        });
        iDel.addActionListener(e -> {
            int r = it.getSelectedRow();
            if (r < 0) { err("Pilih item yang akan dihapus."); return; }
            Item x = items.get(r);
            if (batches.stream().anyMatch(b -> b.itemId.equals(x.id))) { err("Item sudah punya batch, tidak bisa dihapus."); return; }
            if (!ok("Hapus item " + x.id + " - " + x.nama + "?")) return;
            items.remove(r); done();
        });
        JPanel iTop = new JPanel(new BorderLayout()); iTop.setOpaque(false);
        iTop.add(west(itf), BorderLayout.NORTH); iTop.add(flow(iAdd, iDel), BorderLayout.CENTER);
        JPanel iPanel = new JPanel(new BorderLayout(0, 8)); iPanel.setBorder(new EmptyBorder(10, 10, 10, 10));
        iPanel.add(iTop, BorderLayout.NORTH); iPanel.add(new JScrollPane(it), BorderLayout.CENTER);
        refreshers.add(() -> {
            fillCombo(ck, kategori.stream().map(k -> k.kode + " - " + k.nama).collect(Collectors.toList()));
            im.setRowCount(0);
            for (Item i : items) im.addRow(new Object[]{i.id, i.kode, i.nama, i.satuan, IDR.format(i.harga)});
        });

        tp.addTab("Kategori", kPanel); tp.addTab("Item / Barang", iPanel);
        pg.add(tp, BorderLayout.CENTER);
        return pg;
    }
// ===================== MENU 2: BATCH MASUK =====================
    JComponent batchMasuk() {
        JPanel pg = page("Manajemen Batch Masuk", "Setiap kedatangan barang dicatat sebagai batch terpisah. Tanggal masuk otomatis hari ini.");
        JComboBox<String> ci = new JComboBox<>();
        JLabel lm = new JLabel(LocalDate.now().toString()); lm.setFont(lm.getFont().deriveFont(Font.BOLD));
        DatePick fe = new DatePick(LocalDate.now());
        JTextField fq = new JTextField(8);
        JLabel prev = new JLabel("-"); prev.setFont(prev.getFont().deriveFont(Font.BOLD, 14f)); prev.setForeground(TEAL);
        Runnable upd = () -> {
            lm.setText(LocalDate.now().toString());
            Item it = ci.getSelectedItem() == null ? null : item(firstPart(ci.getSelectedItem()));
            prev.setText(it == null ? "-" : genBatchId(it, LocalDate.now()));
        };
        ci.addActionListener(e -> upd.run());
        JPanel f = form();
        row(f, 0, "Barang", ci); row(f, 1, "Tanggal Masuk (otomatis hari ini)", lm); row(f, 2, "Tanggal Kedaluwarsa (pilih)", fe);
        row(f, 3, "Jumlah", fq); row(f, 4, "Batch ID (otomatis)", prev);
        JButton add = new JButton("Simpan Batch");
        BT bt = new BT(() -> b -> !b.musnah);
        add.addActionListener(e -> {
            if (ci.getSelectedItem() == null) { err("Belum ada item. Tambahkan dulu di Menu 1."); return; }
            Item it = item(firstPart(ci.getSelectedItem()));
            LocalDate m = LocalDate.now(), x = fe.get();
            Double q = parseNum(fq.getText());
            if (x.isBefore(m)) { err("Tanggal kedaluwarsa tidak boleh sebelum hari ini (" + m + ")."); return; }
            if (q == null || q <= 0) { err("Jumlah harus lebih dari 0."); return; }
            String id = genBatchId(it, m);
            if (!ok("Simpan batch baru?\n\nBatch ID: " + id + "\nBarang: " + it.nama + "\nJumlah: " + fmt(q) + " " + it.satuan
                    + "\nTanggal masuk: " + m + "\nKedaluwarsa: " + x)) return;
            Batch b = new Batch();
            b.id = id; b.itemId = it.id; b.masuk = m; b.expiry = x; b.qtyAwal = q; b.qty = q;
            batches.add(b);
            log("MASUK", b, q, 0, "Batch baru");
            fe.set(LocalDate.now()); fq.setText("");
            done();
            info("Batch tersimpan dengan ID: " + b.id);
        });
        refreshers.add(() -> { fillCombo(ci, items.stream().map(this::itemLabel).collect(Collectors.toList())); upd.run(); });
        JPanel top = new JPanel(new BorderLayout()); top.setOpaque(false);
        top.add(west(f), BorderLayout.NORTH); top.add(flow(add), BorderLayout.CENTER);
        JPanel c = new JPanel(new BorderLayout(0, 8)); c.setOpaque(false);
        c.add(top, BorderLayout.NORTH); c.add(new JScrollPane(bt.t), BorderLayout.CENTER);
        pg.add(c, BorderLayout.CENTER);
        return pg;
    }

    // ===================== MENU 3: MUTASI STOK KELUAR =====================
    JComponent mutasi() {
        JPanel pg = page("Mutasi Stok Keluar", "Pilih batch, lalu kurangi stok. Batch EXPIRED otomatis terkunci. Stok tidak boleh minus.");
        BT bt = new BT(() -> this::aktif);
        JTextField fq = new JTextField(8), fc = new JTextField(24);
        JButton go = new JButton("Kurangi Stok");
        go.addActionListener(e -> {
            Batch b = bt.sel();
            if (b == null) { err("Pilih batch terlebih dahulu."); return; }
            engine();
            Double q = parseNum(fq.getText());
            if (q == null || q <= 0) { err("Jumlah harus lebih dari 0."); return; }
            if (b.locked) { err("Batch " + b.id + " TERKUNCI (" + b.status + ").\nStok tidak dapat dikurangi. Gunakan Menu 6 untuk write-off."); return; }
            if (q > b.qty + 1e-9) { err("Stok tidak cukup. Tersedia: " + fmt(b.qty)); return; }
            if (!ok("Kurangi stok batch " + b.id + " sebanyak " + fmt(q) + "?\nSisa setelah dikurangi: " + fmt(Math.max(0, b.qty - q)))) return;
            b.qty = Math.max(0, b.qty - q);
            log("KELUAR", b, q, 0, fc.getText().isBlank() ? "Pengurangan stok" : fc.getText());
            fq.setText(""); fc.setText("");
            done();
        });
        JPanel f = form(); row(f, 0, "Jumlah keluar", fq); row(f, 1, "Catatan (opsional)", fc);
        JPanel s = new JPanel(new BorderLayout()); s.setOpaque(false);
        JLabel hint = new JLabel("Tips: pakai batch teratas (kedaluwarsa terdekat) lebih dulu - prinsip FEFO.");
        hint.setForeground(Color.GRAY);
        s.add(hint, BorderLayout.NORTH); s.add(west(f), BorderLayout.CENTER); s.add(flow(go), BorderLayout.SOUTH);
        pg.add(new JScrollPane(bt.t), BorderLayout.CENTER);
        pg.add(s, BorderLayout.SOUTH);
        return pg;
    }

    // ===================== MENU 4: THRESHOLD =====================
    JComponent threshold() {
        JPanel pg = page("Batas Peringatan Kedaluwarsa", "Tiap kategori punya batas sendiri. Barang ditandai kuning jika sisa umurnya sama dengan atau kurang dari batas (hari).");
        JTable t = mk(new String[]{"Kode", "Kategori", "Batas Peringatan (hari)"}, -1);
        DefaultTableModel m = (DefaultTableModel) t.getModel();
        JSpinner cs = new JSpinner(new SpinnerNumberModel(DEFAULT_HARI, 0, 365, 1));
        JButton ab = new JButton("Simpan Batas untuk Kategori Terpilih");
        t.getSelectionModel().addListSelectionListener(e -> {
            int r = t.getSelectedRow();
            if (!e.getValueIsAdjusting() && r >= 0 && r < kategori.size()) cs.setValue(kategori.get(r).warning);
        });
        ab.addActionListener(e -> {
            int r = t.getSelectedRow();
            if (r < 0) { err("Pilih kategori pada tabel dahulu."); return; }
            Kategori k = kategori.get(r); int v = (Integer) cs.getValue();
            if (!ok("Ubah batas peringatan kategori " + k.nama + " menjadi " + v + " hari?")) return;
            k.warning = v; done();
        });
        refreshers.add(() -> {
            int sel = t.getSelectedRow();
            m.setRowCount(0);
            for (Kategori k : kategori) m.addRow(new Object[]{k.kode, k.nama, k.warning});
            if (sel >= 0 && sel < m.getRowCount()) t.setRowSelectionInterval(sel, sel);
        });
        JLabel note = new JLabel("Contoh: Makanan 7 hari, Obat 14 hari. Pilih kategori di tabel, atur hari, lalu simpan.");
        note.setForeground(Color.GRAY);
        JPanel top = new JPanel(new GridLayout(2, 1)); top.setOpaque(false);
        top.add(flow(note));
        top.add(flow(new JLabel("Batas peringatan (hari):"), cs, ab));
        JPanel c = new JPanel(new BorderLayout(0, 10)); c.setOpaque(false);
        c.add(top, BorderLayout.NORTH); c.add(new JScrollPane(t), BorderLayout.CENTER);
        pg.add(c, BorderLayout.CENTER);
        return pg;
    }

    // ===================== MENU 5: PERINGATAN & SORTING =====================
    JComponent peringatan() {
        JPanel pg = page("Peringatan & Sorting Terdekat", "Urut ascending: kedaluwarsa paling dekat di paling atas.");
        JComboBox<String> mode = new JComboBox<>(new String[]{"Semua batch aktif", "Hanya Peringatan & Expired"});
        BT bt = new BT(() -> {
            boolean only = mode.getSelectedIndex() == 1;
            return b -> aktif(b) && (!only || b.status.equals("PERINGATAN") || b.status.equals("EXPIRED"));
        });
        mode.addActionListener(e -> bt.reload());
        JLabel legend = new JLabel("  Kuning = hampir kedaluwarsa (sisa hari <= batas peringatan)   |   Merah = Expired (terkunci)   |   Putih = Aman");
        legend.setForeground(Color.GRAY);
        JPanel top = new JPanel(new BorderLayout()); top.setOpaque(false);
        top.add(flow(new JLabel("Tampilkan:"), mode), BorderLayout.WEST); top.add(legend, BorderLayout.CENTER);
        JPanel c = new JPanel(new BorderLayout(0, 8)); c.setOpaque(false);
        c.add(top, BorderLayout.NORTH); c.add(new JScrollPane(bt.t), BorderLayout.CENTER);
        pg.add(c, BorderLayout.CENTER);
        return pg;
    }

    // ===================== MENU 6: KARANTINA & WRITE-OFF =====================
    JComponent karantina() {
        JPanel pg = page("Karantina / Expired & Write-off", "Batch kedaluwarsa terkunci di sini. Musnahkan untuk mencatat kerugian.");
        BT bt = new BT(() -> b -> b.status.equals("EXPIRED"));
        JTextField fc = new JTextField(24);
        JLabel potensi = new JLabel(), realisasi = new JLabel();
        potensi.setFont(potensi.getFont().deriveFont(Font.BOLD)); realisasi.setFont(realisasi.getFont().deriveFont(Font.BOLD));
        potensi.setForeground(RED); realisasi.setForeground(NAVY);
        JButton one = new JButton("Musnahkan Terpilih"), all = new JButton("Musnahkan Semua Expired");
        one.addActionListener(e -> {
            Batch b = bt.sel();
            if (b == null) { err("Pilih batch expired pada tabel."); return; }
            if (JOptionPane.showConfirmDialog(this, "Musnahkan batch " + b.id + " (" + fmt(b.qty) + ")?", "Konfirmasi", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
            writeOff(b, fc.getText()); fc.setText(""); done();
        });
        all.addActionListener(e -> {
            List<Batch> exp = batches.stream().filter(b -> b.status.equals("EXPIRED")).collect(Collectors.toList());
            if (exp.isEmpty()) { info("Tidak ada batch expired."); return; }
            if (JOptionPane.showConfirmDialog(this, "Musnahkan " + exp.size() + " batch expired?", "Konfirmasi", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
            exp.forEach(b -> writeOff(b, fc.getText())); fc.setText(""); done();
        });
        refreshers.add(() -> {
            double p = 0;
            for (Batch b : batches) if (b.status.equals("EXPIRED")) { Item it = item(b.itemId); p += it == null ? 0 : b.qty * it.harga; }
            potensi.setText("Potensi kerugian (belum dimusnahkan): " + IDR.format(p));
            realisasi.setText("Kerugian terealisasi (write-off): " + IDR.format(logs.stream().filter(l -> l.tipe.equals("WRITE-OFF")).mapToDouble(l -> l.rugi).sum()));
        });
        JPanel s = new JPanel(new GridLayout(3, 1)); s.setOpaque(false);
        s.add(flow(potensi)); s.add(flow(realisasi));
        s.add(flow(new JLabel("Catatan:"), fc, one, all));
        pg.add(new JScrollPane(bt.t), BorderLayout.CENTER);
        pg.add(s, BorderLayout.SOUTH);
        return pg;
    }

    void writeOff(Batch b, String cat) {
        Item it = item(b.itemId);
        double rugi = it == null ? 0 : b.qty * it.harga;
        log("WRITE-OFF", b, b.qty, rugi, cat.isBlank() ? "Pemusnahan barang kedaluwarsa" : cat);
        b.qty = 0; b.musnah = true;
    }

    // ===================== MENU 7: AUDIT TRAIL =====================
    JComponent audit() {
        JPanel pg = page("Audit Trail & History Log", "Riwayat seluruh aktivitas stok (terbaru di atas).");
        JComboBox<String> fl = new JComboBox<>(new String[]{"SEMUA", "MASUK", "KELUAR", "WRITE-OFF"});
        JTable t = mk(new String[]{"Waktu", "Tipe", "Batch ID", "Barang", "Jumlah", "Kerugian", "Catatan"}, -1);
        DefaultTableModel m = (DefaultTableModel) t.getModel();
        JLabel total = new JLabel(); total.setFont(total.getFont().deriveFont(Font.BOLD)); total.setForeground(RED);
        Runnable rf = () -> {
            m.setRowCount(0);
            String f = (String) fl.getSelectedItem();
            for (int i = logs.size() - 1; i >= 0; i--) {
                Log l = logs.get(i);
                if (!"SEMUA".equals(f) && !l.tipe.equals(f)) continue;
                m.addRow(new Object[]{l.waktu.format(TS), l.tipe, l.batchId, l.barang, fmt(l.qty), l.rugi > 0 ? IDR.format(l.rugi) : "-", l.catatan});
            }
            total.setText("Total kerugian write-off: " + IDR.format(logs.stream().mapToDouble(l -> l.rugi).sum()));
        };
        fl.addActionListener(e -> rf.run());
        refreshers.add(rf);
        JPanel top = new JPanel(new BorderLayout()); top.setOpaque(false);
        top.add(flow(new JLabel("Filter tipe:"), fl), BorderLayout.WEST); top.add(flow(total), BorderLayout.EAST);
        JPanel c = new JPanel(new BorderLayout(0, 8)); c.setOpaque(false);
        c.add(top, BorderLayout.NORTH); c.add(new JScrollPane(t), BorderLayout.CENTER);
        pg.add(c, BorderLayout.CENTER);
        return pg;
    }

    // ===================== MENU 8: KELUAR & AUTO-SAVE =====================
    void keluar() {
        if (JOptionPane.showConfirmDialog(this, "Simpan semua data dan keluar?", "Keluar", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
            saveAll();
            dispose();
            System.exit(0);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                for (UIManager.LookAndFeelInfo i : UIManager.getInstalledLookAndFeels())
                    if (i.getName().equals("Nimbus")) { UIManager.setLookAndFeel(i.getClassName()); break; }
            } catch (Exception ignored) { }
            new StokKedaluwarsaApp().setVisible(true);
        });
    }
}