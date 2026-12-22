package njava.macrozm;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A small pure-Java reader for .xlsx workbooks (the format of the Bank of Zambia
 * and ZamStats spreadsheets). It reads the values Excel saved with the file
 * (formulas are not recomputed), which cells are formatted as dates, and the
 * indent of each cell (used to build names of nested rows).
 *
 * <pre>
 *   String[] names = Xlsx.sheets(file);
 *   Xlsx.Sheet s = Xlsx.read(file, "Inflation");     // or a sheet number from 1
 *   s.num[r][c], s.txt[r][c], s.isDate[r][c]           // 0-based rows and columns
 * </pre>
 */
public final class Xlsx {
    private Xlsx() { }

    /** One worksheet as dense matrices (rows x columns, 0-based). */
    public static final class Sheet {
        /** Sheet name as written in the workbook. */
        public final String name;
        /** Numeric cells (NaN where the cell is text or empty). */
        public final double[][] num;
        /** Text cells ("" where the cell is numeric or empty). */
        public final String[][] txt;
        /** true where a numeric cell is formatted as a date (an Excel serial number). */
        public final boolean[][] isDate;
        /** Indent level of each cell (Excel "increase indent"). */
        public final int[][] indent;
        /** Merged cell ranges {firstRow, firstCol, lastRow, lastCol} (0-based). */
        public final List<int[]> merged;

        Sheet(String name, double[][] num, String[][] txt, boolean[][] isDate, int[][] indent, List<int[]> merged) {
            this.name = name; this.num = num; this.txt = txt; this.isDate = isDate; this.indent = indent; this.merged = merged;
        }

        public int rows() { return num.length; }
        public int cols() { return num.length == 0 ? 0 : num[0].length; }

        /** The cell as shown: text, number, or yyyy-mm-dd for date cells (row and column from 1, like Excel). */
        public String cell(int row, int col) {
            int r = row - 1, c = col - 1;
            if (r < 0 || r >= rows() || c < 0 || c >= cols()) return "";
            if (!txt[r][c].isEmpty()) return txt[r][c];
            if (Double.isNaN(num[r][c])) return "";
            if (isDate[r][c]) return MacroZM.datestr(MacroZM.xldate(num[r][c]));
            double v = num[r][c];
            return v == Math.rint(v) && Math.abs(v) < 1e15 ? String.valueOf((long) v) : String.valueOf(v);
        }

        /** Prints the top-left corner of the sheet (rows x cols cells) to look at its layout. */
        public void print(int nrows, int ncols) {
            int nr = Math.min(nrows, rows()), nc = Math.min(ncols, cols());
            System.out.println();
            System.out.println("  " + name.strip() + "  (" + rows() + " rows x " + cols() + " columns; first " + nr + " x " + nc + ")");
            StringBuilder h = new StringBuilder("  row ");
            for (int c = 0; c < nc; c++) h.append(String.format("| %-14s", MacroZM.colName(c + 1)));
            System.out.println(h);
            for (int r = 0; r < nr; r++) {
                StringBuilder b = new StringBuilder(String.format("  %3d ", r + 1));
                for (int c = 0; c < nc; c++) {
                    String s = cell(r + 1, c + 1).strip();
                    double v = num[r][c];
                    if (txt[r][c].isEmpty() && !isDate[r][c] && !Double.isNaN(v) && v != Math.rint(v))
                        s = Math.abs(v) >= 1e5 ? String.format(java.util.Locale.ROOT, "%,.0f", v) : String.format(java.util.Locale.ROOT, "%.2f", v);
                    s = MzmTable.ascii(s);
                    if (s.length() > 14) s = s.substring(0, 13) + "~";
                    b.append(String.format("| %-14s", s));
                }
                System.out.println(b);
            }
        }

        public void print() { print(15, 6); }

        @Override public String toString() { return "Sheet \"" + name.strip() + "\" (" + rows() + " rows x " + cols() + " columns)"; }
    }

    // ------------------------------------------------------------------ workbook parts, parsed once per file

    private static final class Book {
        String[] names, files;
        String[] sst;
        boolean[] xfDate;
        int[] xfIndent;
    }

    private static final Map<String, Book> BOOKS = new HashMap<>();

    /** Sheet names of a workbook, in workbook order. */
    public static String[] sheets(String file) { return book(file).names.clone(); }

    /** Reads one sheet by number (from 1). */
    public static Sheet read(String file, int sheet) {
        Book b = book(file);
        if (sheet < 1 || sheet > b.names.length)
            throw new IllegalArgumentException("Xlsx.read: sheet number " + sheet + " out of range 1.." + b.names.length);
        return readSheet(file, b, sheet - 1);
    }

    /** Reads one sheet by name; the name is forgiving (case, blanks and punctuation ignored, part of the name or common aliases). */
    public static Sheet read(String file, String sheet) {
        Book b = book(file);
        return readSheet(file, b, findSheet(b.names, sheet));
    }

    /** Reads the first sheet. */
    public static Sheet read(String file) { return read(file, 1); }

    private static synchronized Book book(String file) {
        Path p = Path.of(file);
        if (!Files.isRegularFile(p)) throw new IllegalArgumentException("Xlsx: file not found: " + file);
        String key;
        try { key = p.toAbsolutePath() + "|" + Files.size(p) + "|" + Files.getLastModifiedTime(p).toMillis(); }
        catch (IOException e) { throw new IllegalStateException("Xlsx: cannot read " + file + ": " + e.getMessage()); }
        Book b = BOOKS.get(key);
        if (b != null) return b;
        b = new Book();
        try (ZipFile z = new ZipFile(p.toFile())) {
            // sheet names and their r:id, then the relationships
            List<String> names = new ArrayList<>(), rids = new ArrayList<>();
            XMLStreamReader x = xml(z, "xl/workbook.xml", true);
            while (x.hasNext()) {
                if (x.next() == XMLStreamConstants.START_ELEMENT && x.getLocalName().equals("sheet")) {
                    names.add(attr(x, "name"));
                    String rid = null;
                    for (int i = 0; i < x.getAttributeCount(); i++)
                        if (x.getAttributeLocalName(i).equals("id")) rid = x.getAttributeValue(i);
                    rids.add(rid == null ? "" : rid);
                }
            }
            Map<String, String> rel = new HashMap<>();
            x = xml(z, "xl/_rels/workbook.xml.rels", true);
            while (x.hasNext())
                if (x.next() == XMLStreamConstants.START_ELEMENT && x.getLocalName().equals("Relationship"))
                    rel.put(attr(x, "Id"), attr(x, "Target"));
            b.names = names.toArray(new String[0]);
            b.files = new String[names.size()];
            for (int i = 0; i < b.files.length; i++) {
                String t = rel.getOrDefault(rids.get(i), "");
                if (t.startsWith("/")) t = t.substring(1);
                if (t.startsWith("xl/")) t = t.substring(3);
                b.files[i] = "xl/" + t;
            }
            b.sst = sharedStrings(z);
            styles(z, b);
        } catch (IOException | XMLStreamException e) {
            throw new IllegalStateException("Xlsx: could not read " + file + " (is it a valid .xlsx file?): " + e.getMessage());
        }
        BOOKS.put(key, b);
        return b;
    }

    private static XMLStreamReader xml(ZipFile z, String entry, boolean required) throws IOException, XMLStreamException {
        ZipEntry e = z.getEntry(entry);
        if (e == null) {
            if (required) throw new IOException("missing " + entry);
            return null;
        }
        InputStream in = z.getInputStream(e);
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_COALESCING, true);
        return f.createXMLStreamReader(in, "UTF-8");
    }

    private static String attr(XMLStreamReader x, String name) {
        for (int i = 0; i < x.getAttributeCount(); i++)
            if (x.getAttributeLocalName(i).equals(name)) return x.getAttributeValue(i);
        return null;
    }

    private static String[] sharedStrings(ZipFile z) throws IOException, XMLStreamException {
        XMLStreamReader x = xml(z, "xl/sharedStrings.xml", false);
        if (x == null) return new String[0];
        List<String> out = new ArrayList<>();
        StringBuilder cur = null;
        int rph = 0;
        boolean inT = false;
        while (x.hasNext()) {
            int ev = x.next();
            if (ev == XMLStreamConstants.START_ELEMENT) {
                String n = x.getLocalName();
                if (n.equals("si")) cur = new StringBuilder();
                else if (n.equals("rPh")) rph++;
                else if (n.equals("t") && rph == 0) inT = true;
            } else if (ev == XMLStreamConstants.END_ELEMENT) {
                String n = x.getLocalName();
                if (n.equals("si")) { out.add(clean(cur.toString())); cur = null; }
                else if (n.equals("rPh")) rph--;
                else if (n.equals("t")) inT = false;
            } else if ((ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA) && inT && cur != null) {
                cur.append(x.getText());
            }
        }
        return out.toArray(new String[0]);
    }

    private static void styles(ZipFile z, Book b) throws IOException, XMLStreamException {
        XMLStreamReader x = xml(z, "xl/styles.xml", false);
        b.xfDate = new boolean[0];
        b.xfIndent = new int[0];
        if (x == null) return;
        Map<Integer, String> custom = new HashMap<>();
        List<Integer> fid = new ArrayList<>(), ind = new ArrayList<>();
        boolean inXfs = false;
        while (x.hasNext()) {
            int ev = x.next();
            if (ev == XMLStreamConstants.START_ELEMENT) {
                String n = x.getLocalName();
                if (n.equals("numFmt")) {
                    try { custom.put(Integer.parseInt(attr(x, "numFmtId")), attr(x, "formatCode")); } catch (RuntimeException ignored) { }
                } else if (n.equals("cellXfs")) inXfs = true;
                else if (inXfs && n.equals("xf")) {
                    int f = 0;
                    try { f = Integer.parseInt(attr(x, "numFmtId")); } catch (RuntimeException ignored) { }
                    fid.add(f); ind.add(0);
                } else if (inXfs && n.equals("alignment") && !ind.isEmpty()) {
                    String a = attr(x, "indent");
                    if (a != null) try { ind.set(ind.size() - 1, (int) Double.parseDouble(a)); } catch (RuntimeException ignored) { }
                }
            } else if (ev == XMLStreamConstants.END_ELEMENT && x.getLocalName().equals("cellXfs")) {
                break;
            }
        }
        int n = fid.size();
        b.xfDate = new boolean[n];
        b.xfIndent = new int[n];
        for (int i = 0; i < n; i++) {
            int f = fid.get(i);
            boolean d = (f >= 14 && f <= 22) || (f >= 27 && f <= 36) || (f >= 45 && f <= 47) || (f >= 50 && f <= 58);
            if (custom.containsKey(f)) d = isDateCode(custom.get(f));
            b.xfDate[i] = d;
            b.xfIndent[i] = ind.get(i);
        }
    }

    /** Does an Excel number format code show a date? (text in quotes, [colour] and \ escapes are ignored) */
    static boolean isDateCode(String code) {
        if (code == null || code.equalsIgnoreCase("general")) return false;
        boolean inq = false, inb = false, esc = false;
        for (char ch : code.toCharArray()) {
            if (esc) { esc = false; continue; }
            if (ch == '\\') { esc = true; continue; }
            if (ch == '"') { inq = !inq; continue; }
            if (inq) continue;
            if (ch == '[') { inb = true; continue; }
            if (ch == ']') { inb = false; continue; }
            if (inb) continue;
            if ("dmyDMY".indexOf(ch) >= 0) return true;
        }
        return false;
    }

    private static Sheet readSheet(String file, Book b, int k) {
        List<int[]> pos = new ArrayList<>();       // row, col, style
        List<String> typ = new ArrayList<>(), val = new ArrayList<>();
        List<int[]> merged = new ArrayList<>();
        try (ZipFile z = new ZipFile(file)) {
            XMLStreamReader x = xml(z, b.files[k], true);
            int row = -1, col = -1, style = 0;
            String t = null;
            StringBuilder v = null;
            boolean inV = false, inIs = false, inT = false;
            int rph = 0;
            int lastRow = -1, lastCol = -1;
            while (x.hasNext()) {
                int ev = x.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String n = x.getLocalName();
                    switch (n) {
                        case "row" -> {
                            String r = attr(x, "r");
                            lastRow = r != null ? Integer.parseInt(r) - 1 : lastRow + 1;
                            lastCol = -1;
                        }
                        case "c" -> {
                            String r = attr(x, "r");
                            if (r != null) {
                                int i = 0;
                                while (i < r.length() && Character.isLetter(r.charAt(i))) i++;
                                col = colIndex(r.substring(0, i)) - 1;
                                row = Integer.parseInt(r.substring(i)) - 1;
                            } else { row = lastRow; col = lastCol + 1; }
                            lastCol = col;
                            t = attr(x, "t");
                            String s = attr(x, "s");
                            style = 0;
                            if (s != null) try { style = Integer.parseInt(s); } catch (NumberFormatException ignored) { }
                            v = null;
                        }
                        case "v" -> { inV = true; v = new StringBuilder(); }
                        case "is" -> { inIs = true; v = new StringBuilder(); }
                        case "rPh" -> rph++;
                        case "t" -> { if (inIs && rph == 0) inT = true; }
                        case "mergeCell" -> {
                            String ref = attr(x, "ref");
                            if (ref != null && ref.contains(":")) {
                                int[] a = cellRef(ref.substring(0, ref.indexOf(':'))), b2 = cellRef(ref.substring(ref.indexOf(':') + 1));
                                if (a != null && b2 != null) merged.add(new int[]{a[0], a[1], b2[0], b2[1]});
                            }
                        }
                        default -> { }
                    }
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String n = x.getLocalName();
                    switch (n) {
                        case "v" -> inV = false;
                        case "is" -> inIs = false;
                        case "t" -> inT = false;
                        case "rPh" -> rph--;
                        case "c" -> {
                            if (v != null && v.length() > 0 && row >= 0 && col >= 0) {
                                pos.add(new int[]{row, col, style});
                                typ.add(t == null ? "" : t);
                                val.add(v.toString());
                            }
                            v = null;
                        }
                        default -> { }
                    }
                } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA) {
                    if ((inV || inT) && v != null) v.append(x.getText());
                }
            }
        } catch (IOException | XMLStreamException e) {
            throw new IllegalStateException("Xlsx: could not read sheet \"" + b.names[k] + "\" of " + file + ": " + e.getMessage());
        }
        int nr = 0, nc = 0;
        for (int[] p : pos) { nr = Math.max(nr, p[0] + 1); nc = Math.max(nc, p[1] + 1); }
        double[][] num = new double[nr][nc];
        String[][] txt = new String[nr][nc];
        boolean[][] isd = new boolean[nr][nc];
        int[][] ind = new int[nr][nc];
        for (int r = 0; r < nr; r++) { Arrays.fill(num[r], Double.NaN); Arrays.fill(txt[r], ""); }
        for (int i = 0; i < pos.size(); i++) {
            int r = pos.get(i)[0], c = pos.get(i)[1], s = pos.get(i)[2];
            String ty = typ.get(i), vv = val.get(i);
            if (s < b.xfIndent.length) ind[r][c] = b.xfIndent[s];
            switch (ty) {
                case "", "n" -> {
                    num[r][c] = parse(vv);
                    if (s < b.xfDate.length) isd[r][c] = b.xfDate[s];
                }
                case "s" -> {
                    try {
                        int si = Integer.parseInt(vv.strip());
                        if (si >= 0 && si < b.sst.length) txt[r][c] = b.sst[si];
                    } catch (NumberFormatException ignored) { }
                }
                case "b" -> num[r][c] = parse(vv);
                default -> txt[r][c] = clean(vv);     // str, inlineStr, d, e
            }
        }
        return new Sheet(b.names[k], num, txt, isd, ind, merged);
    }

    /** "C3" -> {row 2, col 2} (0-based); null when unreadable. */
    private static int[] cellRef(String r) {
        int i = 0;
        while (i < r.length() && Character.isLetter(r.charAt(i))) i++;
        try { return new int[]{Integer.parseInt(r.substring(i)) - 1, colIndex(r.substring(0, i)) - 1}; }
        catch (RuntimeException e) { return null; }
    }

    private static double parse(String s) {
        try { return Double.parseDouble(s.strip()); } catch (NumberFormatException e) { return Double.NaN; }
    }

    /** Line breaks become blanks; typographic dashes, quotes and no-break spaces become plain ASCII. */
    static String clean(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            switch (c) {
                case '\n', '\r', '\t', '\u00A0', '\u2007', '\u202F', '\u2009' -> b.append(' ');
                case '\u2013', '\u2014', '\u2012', '\u2212' -> b.append('-');
                case '\u2018', '\u2019', '\u02BC' -> b.append('\'');
                case '\u201C', '\u201D' -> b.append('"');
                case '\u2022' -> b.append('*');
                case '\u2026' -> b.append("...");
                default -> b.append(c);
            }
        }
        return b.toString();
    }

    /** "A" -> 1, "Z" -> 26, "AA" -> 27, "XFD" -> 16384. */
    public static int colIndex(String letters) {
        int c = 0;
        for (char ch : letters.toUpperCase().toCharArray()) c = c * 26 + (ch - 'A' + 1);
        return c;
    }

    // ------------------------------------------------------------------ forgiving sheet names

    private static final String[][] SHEET_ALIASES = {
            {"tbill", "govtsecuritiesyieldrates"}, {"tbills", "govtsecuritiesyieldrates"},
            {"treasurybill", "govtsecuritiesyieldrates"}, {"treasurybills", "govtsecuritiesyieldrates"},
            {"yield", "govtsecuritiesyieldrates"}, {"yields", "govtsecuritiesyieldrates"},
            {"bondyield", "govtsecuritiesyieldrates"}, {"bondyields", "govtsecuritiesyieldrates"},
            {"interestrates", "newtemplatbankinterestrates"}, {"lendingrates", "newtemplatbankinterestrates"},
            {"moneysupply", "moneysupply"}, {"m1", "moneysupply"}, {"m2", "moneysupply"}, {"m3", "moneysupply"}, {"broadmoney", "moneysupply"},
            {"reer", "realeffectiveexchangerates"}, {"realexchangerate", "realeffectiveexchangerates"},
            {"reservemoney", "reservemoney"}, {"basemoney", "reservemoney"},
            {"exchangerate", "kusdexchangerates"}, {"exchangerates", "kusdexchangerates"}, {"kusd", "kusdexchangerates"}, {"fx", "kusdexchangerates"},
            {"cpi", "inflation"}, {"prices", "inflation"},
            {"copper", "commodityprices"}, {"commodities", "commodityprices"},
            {"tbilltransactions", "treasurybillstransactions"}, {"bonds", "governmentbondtransactions"},
            {"liquidity", "commercialbankliquidity"}, {"credit", "loansandadvancesk"}, {"loans", "loansandadvancesk"}};

    /** Index (0-based) of the sheet a forgiving name means: exact (ignoring case, blanks and punctuation), alias, part of a name, or all its words. */
    static int findSheet(String[] names, String want) {
        String[] nn = new String[names.length];
        for (int i = 0; i < names.length; i++) nn[i] = MacroZM.norm(names[i]);
        String w = MacroZM.norm(want);
        for (int i = 0; i < nn.length; i++) if (nn[i].equals(w)) return i;
        for (String[] a : SHEET_ALIASES)
            if (a[0].equals(w)) for (int i = 0; i < nn.length; i++) if (nn[i].equals(a[1])) return i;
        List<Integer> k = new ArrayList<>();
        if (!w.isEmpty()) for (int i = 0; i < nn.length; i++) if (nn[i].contains(w)) k.add(i);
        if (k.isEmpty()) {
            List<String> ws = new ArrayList<>();
            for (String t : want.toLowerCase().split("[ \\-_/.]+")) { String q = MacroZM.norm(t); if (!q.isEmpty()) ws.add(q); }
            if (!ws.isEmpty())
                for (int i = 0; i < nn.length; i++) {
                    boolean ok = true;
                    for (String q : ws) if (!nn[i].contains(q)) { ok = false; break; }
                    if (ok) k.add(i);
                }
        }
        if (k.size() == 1) return k.get(0);
        StringBuilder list = new StringBuilder();
        if (k.isEmpty()) {
            for (String s : names) list.append("\n    ").append(s.strip());
            throw new IllegalArgumentException("no sheet matches \"" + want + "\". Sheets are:" + list);
        }
        List<String> seen = new ArrayList<>();
        for (int i : k) if (!seen.contains(names[i].strip())) { seen.add(names[i].strip()); list.append("\n    ").append(names[i].strip()); }
        throw new IllegalArgumentException("\"" + want + "\" matches several sheets; give one of:" + list);
    }
}
