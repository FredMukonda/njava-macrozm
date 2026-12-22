package njava.macrozm;

import tech.tablesaw.api.DoubleColumn;
import tech.tablesaw.api.StringColumn;
import tech.tablesaw.api.Table;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A list of published files (newest first): Bank of Zambia releases ({@link MacroZM#releases}, {@link MacroZM#search})
 * or ZamStats spreadsheets ({@link MacroZM#zsfiles}). Files are numbered from 1, as printed.
 * <pre>
 *   MzmFiles rel = MacroZM.releases("Balance of Payment");
 *   String path = rel.download(1);        // newest file, kept in the cache folder
 *   rel.get(1).filename()
 * </pre>
 */
public final class MzmFiles {
    /** One published file. date = publication (or upload) date yyyy-mm-dd; fid grows with each upload (larger = newer). */
    public record File(String title, String date, String updated, String filename, String url, String mime, double bytes,
                       long fid, String label, String category) {
        @Override public String toString() { return date + "  " + filename + "  [" + category + "]"; }
    }

    /** What the list holds, e.g. "Balance of Payment Statistics" or "ZamStats spreadsheets". */
    public final String what;
    private final List<File> files;

    MzmFiles(String what, List<File> files) { this.what = what; this.files = files; }

    public int size() { return files.size(); }
    /** The k-th file (from 1, as printed). */
    public File get(int k) { check(k); return files.get(k - 1); }
    /** All files, newest first. */
    public List<File> files() { return List.copyOf(files); }
    /** Web address of the k-th file. */
    public String url(int k) { return get(k).url(); }
    /** Downloads the k-th file into the cache folder (once) and returns its local path. */
    public String download(int k) { return MacroZM.download(get(k).url(), false); }
    /** Downloads the k-th file again even if it is in the cache. */
    public String download(int k, boolean force) { return MacroZM.download(get(k).url(), force); }

    /** The files whose title, file name or label contain the text (or all its words, in any order). */
    public MzmFiles filter(String pattern) {
        List<File> out = new ArrayList<>();
        for (File f : files) if (MacroZM.matches(f.title() + " | " + f.filename() + " | " + f.label(), pattern)) out.add(f);
        return new MzmFiles(what + " matching \"" + pattern + "\"", out);
    }

    private void check(int k) {
        if (k < 1 || k > files.size()) throw new IllegalArgumentException("file number " + k + " out of range 1.." + files.size());
    }

    /** Prints the newest 15 files. */
    public void print() { print(15); }

    /** Prints the newest n files. */
    public void print(int n) {
        System.out.println();
        System.out.println("  " + MzmTable.ascii(what) + ": " + files.size() + " files");
        for (int i = 0; i < Math.min(n, files.size()); i++) {
            File f = files.get(i);
            String cat = what.equals(f.category()) ? "" : "  [" + f.category() + "]";
            System.out.println(String.format("  %3d  %s  %-5s %s%s", i + 1, f.date(), f.mime(), MzmTable.ascii(f.filename()), MzmTable.ascii(cat)));
        }
        if (files.size() > n) System.out.println("  ... (" + (files.size() - n) + " more; print(" + files.size() + ") lists all)");
    }

    /** As a Tablesaw table (one row per file). */
    public Table table() {
        int n = files.size();
        String[] t = new String[n], d = new String[n], fn = new String[n], m = new String[n], u = new String[n], c = new String[n];
        double[] b = new double[n], id = new double[n];
        for (int i = 0; i < n; i++) {
            File f = files.get(i);
            t[i] = f.title(); d[i] = f.date(); fn[i] = f.filename(); m[i] = f.mime(); u[i] = f.url(); c[i] = f.category();
            b[i] = f.bytes(); id[i] = f.fid();
        }
        return Table.create(what).addColumns(StringColumn.create("date", d), StringColumn.create("title", t),
                StringColumn.create("filename", fn), StringColumn.create("type", m), DoubleColumn.create("bytes", b),
                DoubleColumn.create("upload", id), StringColumn.create("category", c), StringColumn.create("url", u));
    }

    @Override public String toString() {
        return "MzmFiles \"" + MzmTable.ascii(what) + "\": " + files.size() + " files"
                + (files.isEmpty() ? "" : ", newest " + files.get(0).date() + " " + MzmTable.ascii(files.get(0).filename()));
    }

    static String mimeShort(String mime) {
        if (mime == null) return "";
        return switch (mime.toLowerCase(Locale.ROOT)) {
            case "application/pdf" -> "pdf";
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx";
            case "application/vnd.ms-excel" -> "xls";
            case "text/csv" -> "csv";
            case "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx";
            default -> mime;
        };
    }
}
