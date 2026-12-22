package njava.macrozm;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds the time axis of a spreadsheet and turns it into a {@link MzmTable} (port of macrozm's mzm_table). */
final class TableReader {
    private TableReader() { }

    static final String[] MON = {"jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"};

    private static final Pattern[] PERIOD_TXT = {
            Pattern.compile("^(19|20)\\d\\d ?[-_/ ]? ?q[1-4]\\*?$"),
            Pattern.compile("^q[1-4] ?[-_/ ]? ?(19|20)\\d\\d\\*?$"),
            Pattern.compile("^(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[ .,/\\-]*((19|20)\\d\\d|\\d\\d)\\*?$"),
            Pattern.compile("^(19|20)\\d\\d ?[-/m] ?(0?[1-9]|1[0-2])\\*?$"),
            Pattern.compile("^\\d{1,2}[/.\\-]\\d{1,2}[/.\\-](19|20)\\d\\d$")};
    private static final Pattern DMY = Pattern.compile("^\\d{1,2}[/.\\-]\\d{1,2}[/.\\-](19|20)\\d\\d$");
    private static final Pattern YEAR4 = Pattern.compile("(19|20)\\d\\d");
    private static final Pattern YEAR2_END = Pattern.compile("\\d\\d$");
    private static final Pattern QUARTER = Pattern.compile("q[1-4]");
    private static final Pattern NUM12 = Pattern.compile("\\d{1,2}");
    private static final Pattern FORMULA_HINT = Pattern.compile("^[A-Z]( *[-+/*] *([A-Z]|[0-9]+))+$");
    private static final Pattern SECTION = Pattern.compile("^[A-Z]\\. .*");
    private static final Pattern CODED = Pattern.compile("^[A-Za-z0-9]{1,3}(\\.[0-9]+)+\\.? .*");
    private static final Pattern NUMERIC_CODE = Pattern.compile("^[0-9.]+$");

    // ------------------------------------------------------------------ the table finder

    static MzmTable build(Xlsx.Sheet sh, String source) {
        int nr = sh.rows(), nc = sh.cols();
        String sname = sh.name.strip();
        if (nr == 0 || nc == 0) throw new IllegalArgumentException("MacroZM.table: sheet \"" + sname + "\" is empty");
        double[][] num = new double[nr][];
        String[][] txt = new String[nr][];
        for (int r = 0; r < nr; r++) { num[r] = sh.num[r].clone(); txt[r] = sh.txt[r].clone(); }
        boolean[][] P = new boolean[nr][nc];
        for (int r = 0; r < nr; r++) for (int c = 0; c < nc; c++) P[r][c] = sh.isDate[r][c] && !Double.isNaN(num[r][c]);
        quarterRow(num, txt);
        // years typed as text ("2010") count as numbers
        for (int r = 0; r < nr; r++) for (int c = 0; c < nc; c++)
            if (Double.isNaN(num[r][c]) && !txt[r][c].isEmpty() && txt[r][c].strip().matches("(19|20)\\d\\d"))
                num[r][c] = Double.parseDouble(txt[r][c].strip());
        boolean[][] T = new boolean[nr][nc];
        for (int r = 0; r < nr; r++) for (int c = 0; c < nc; c++) T[r][c] = isPeriodText(txt[r][c]);
        // plain year numbers running along a row or a column, upwards or downwards
        boolean[][] Y = new boolean[nr][nc], Yok = new boolean[nr][nc];
        for (int r = 0; r < nr; r++) for (int c = 0; c < nc; c++) {
            double v = num[r][c];
            Y[r][c] = !Double.isNaN(v) && !sh.isDate[r][c] && v == Math.rint(v) && v >= 1950 && v <= 2100;
        }
        for (int r = 0; r < nr; r++) {
            List<Integer> cs = new ArrayList<>();
            for (int c = 0; c < nc; c++) if (Y[r][c]) cs.add(c);
            if (cs.size() < 3) continue;
            double[] v = new double[cs.size()];
            for (int i = 0; i < v.length; i++) v[i] = num[r][cs.get(i)];
            boolean[] ok = yearRun(v);
            for (int i = 0; i < v.length; i++) Yok[r][cs.get(i)] = ok[i];
        }
        for (int c = 0; c < nc; c++) {
            List<Integer> rs = new ArrayList<>();
            for (int r = 0; r < nr; r++) if (Y[r][c]) rs.add(r);
            if (rs.size() < 3) continue;
            double[] v = new double[rs.size()];
            for (int i = 0; i < v.length; i++) v[i] = num[rs.get(i)][c];
            boolean[] ok = yearRun(v);
            for (int i = 0; i < v.length; i++) Yok[rs.get(i)][c] |= ok[i];
        }
        // year x month grid (years down, Jan..Dec across): monthly series
        MzmTable g = monthGrid(num, txt, Yok, source, sname);
        if (g != null) return g;

        boolean[][] per = new boolean[nr][nc];
        int cs = -1, ci = 0, rs = -1, ri = 0;
        int[] colSum = new int[nc];
        for (int r = 0; r < nr; r++) {
            int s = 0;
            for (int c = 0; c < nc; c++) {
                per[r][c] = P[r][c] || T[r][c] || Yok[r][c];
                if (per[r][c]) { s++; colSum[c]++; }
            }
            if (s > rs) { rs = s; ri = r; }
        }
        for (int c = 0; c < nc; c++) if (colSum[c] > cs) { cs = colSum[c]; ci = c; }
        if (Math.max(cs, rs) < 3)
            throw new IllegalArgumentException("MacroZM.table: no date column or period row found in sheet \"" + sname
                    + "\".\nUse MacroZM.readXlsx(file, sheet) to read the raw cells.");

        String orient, ttl = "";
        String[] labels, plab;
        LocalDate[] pdate;
        double[][] values;               // periods x series
        if (cs >= rs) {
            orient = "vertical";
            int tc = ci;
            List<Integer> drows = new ArrayList<>();
            for (int r = 0; r < nr; r++) if (per[r][tc]) drows.add(r);
            List<Integer> keep = new ArrayList<>();
            for (int c = 0; c < nc; c++) {
                if (c == tc) continue;
                int cnt = 0, dcnt = 0;
                for (int r : drows) { if (!Double.isNaN(num[r][c])) cnt++; if (P[r][c]) dcnt++; }
                if (cnt > 0 && dcnt < 0.5 * cnt) keep.add(c);
            }
            values = new double[drows.size()][keep.size()];
            for (int i = 0; i < drows.size(); i++) for (int j = 0; j < keep.size(); j++) values[i][j] = num[drows.get(i)][keep.get(j)];
            int h0 = drows.get(0);
            labels = new String[keep.size()];
            Arrays.fill(labels, "");
            if (h0 > 0 && !keep.isEmpty()) {
                String[][] H = new String[h0][nc];
                for (int r = 0; r < h0; r++) for (int c = 0; c < nc; c++) {
                    String t = txt[r][c];
                    H[r][c] = !t.isEmpty() && FORMULA_HINT.matcher(t.strip()).matches() ? "" : t;   // "B - C", "B/E*100"
                }
                // a header merged across columns (Excel "merge and centre") names every column under it
                // (a title alone in its row is left alone: the name finder turns it into the table title)
                for (int[] mg : sh.merged) {
                    if (mg[0] >= h0 || mg[3] <= mg[1] || mg[1] >= nc || H[mg[0]][mg[1]].isBlank()) continue;
                    int filled = 0;
                    for (int c = 0; c < nc; c++) if (!H[mg[0]][c].isBlank()) filled++;
                    if (filled <= 1) continue;
                    for (int c = mg[1] + 1; c <= Math.min(mg[3], nc - 1); c++) if (H[mg[0]][c].isBlank()) H[mg[0]][c] = H[mg[0]][mg[1]];
                }
                String[] tt = new String[1];
                labels = vLabels(H, keep, tt);
                ttl = tt[0];
            }
            for (int j = 0; j < labels.length; j++) if (labels[j].isEmpty()) labels[j] = "col_" + MacroZM.colName(keep.get(j) + 1);
            int n = drows.size();
            double[] pn = new double[n]; String[] pt = new String[n]; boolean[] pd = new boolean[n], py = new boolean[n];
            for (int i = 0; i < n; i++) { int r = drows.get(i); pn[i] = num[r][tc]; pt[i] = txt[r][tc]; pd[i] = P[r][tc]; py[i] = Yok[r][tc]; }
            plab = new String[n]; pdate = new LocalDate[n];
            periods(pn, pt, pd, py, plab, pdate);
        } else {
            orient = "horizontal";
            int tr = ri;
            List<Integer> dcols = new ArrayList<>();
            for (int c = 0; c < nc; c++) if (per[tr][c]) dcols.add(c);
            List<Integer> keep = new ArrayList<>();
            for (int r = tr + 1; r < nr; r++) {
                boolean any = false;
                for (int c : dcols) if (!Double.isNaN(num[r][c])) { any = true; break; }
                if (any) keep.add(r);
            }
            values = new double[dcols.size()][keep.size()];
            for (int i = 0; i < dcols.size(); i++) for (int j = 0; j < keep.size(); j++) values[i][j] = num[keep.get(j)][dcols.get(i)];
            labels = new String[keep.size()];
            Arrays.fill(labels, "");
            int c0 = dcols.get(0);
            if (c0 > 0 && !keep.isEmpty()) {
                List<Integer> rows = new ArrayList<>();
                for (int r = tr + 1; r < nr; r++) rows.add(r);
                labels = hLabels(txt, sh.indent, rows, c0, keep);
            }
            for (int j = 0; j < labels.length; j++) if (labels[j].isEmpty()) labels[j] = "row_" + (keep.get(j) + 1);
            int n = dcols.size();
            double[] pn = new double[n]; String[] pt = new String[n]; boolean[] pd = new boolean[n], py = new boolean[n];
            for (int i = 0; i < n; i++) { int c = dcols.get(i); pn[i] = num[tr][c]; pt[i] = txt[tr][c]; pd[i] = P[tr][c]; py[i] = Yok[tr][c]; }
            plab = new String[n]; pdate = new LocalDate[n];
            periods(pn, pt, pd, py, plab, pdate);
        }
        // drop periods without any value
        List<Integer> ok = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            boolean any = false;
            for (double v : values[i]) if (!Double.isNaN(v)) { any = true; break; }
            if (any) ok.add(i);
        }
        double[][] V = new double[ok.size()][];
        String[] PL = new String[ok.size()];
        LocalDate[] PD = new LocalDate[ok.size()];
        for (int i = 0; i < ok.size(); i++) { V[i] = values[ok.get(i)]; PL[i] = plab[ok.get(i)]; PD[i] = pdate[ok.get(i)]; }
        // newest-first tables are turned round so time runs downwards
        if (PD.length > 1) {
            boolean down = true;
            for (int i = 0; i < PD.length && down; i++) if (PD[i] == null) down = false;
            for (int i = 1; i < PD.length && down; i++) if (!PD[i].isBefore(PD[i - 1])) down = false;
            if (down) { reverse(V); reverse(PL); reverse(PD); }
        }
        return new MzmTable(source, sname, ttl, orient, PL, PD, labels, V);
    }

    private static <T> void reverse(T[] a) {
        for (int i = 0, j = a.length - 1; i < j; i++, j--) { T t = a[i]; a[i] = a[j]; a[j] = t; }
    }

    // ------------------------------------------------------------------ periods

    static boolean isPeriodText(String t) {
        if (t == null || t.isEmpty()) return false;
        String s = squeeze(t.toLowerCase(Locale.ROOT));
        if (s.isEmpty()) return false;
        for (Pattern p : PERIOD_TXT) if (p.matcher(s).matches()) return true;
        return false;
    }

    private static void periods(double[] num, String[] txt, boolean[] isd, boolean[] isyear, String[] lab, LocalDate[] dn) {
        for (int i = 0; i < num.length; i++) {
            if (isyear[i]) {
                lab[i] = String.valueOf((long) num[i]);
                dn[i] = LocalDate.of((int) num[i], 12, 31);
            } else if (isd[i]) {
                dn[i] = MacroZM.xldate(num[i]);
                lab[i] = MacroZM.datestr(dn[i]);
            } else {
                lab[i] = txt[i].strip();
                dn[i] = parsePeriod(lab[i]);
            }
        }
    }

    /** A period label as the last day of the period: "2026 Q2" -> 2026-06-30, "Jan,/2026" -> 2026-01-31, "31/01/2026"; null when unreadable. */
    static LocalDate parsePeriod(String s0) {
        if (s0 == null) return null;
        String s = s0.replace("*", "").strip().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return null;
        if (DMY.matcher(s).matches()) {
            String[] v = s.split("[/.\\-]");
            try { return LocalDate.of(Integer.parseInt(v[2]), Integer.parseInt(v[1]), Integer.parseInt(v[0])); }
            catch (RuntimeException e) { return null; }
        }
        int y;
        String rest;
        Matcher m = YEAR4.matcher(s);
        if (m.find()) {
            y = Integer.parseInt(m.group());
            rest = s.replace(m.group(), "");
        } else {
            m = YEAR2_END.matcher(s);
            if (!m.find()) return null;
            y = Integer.parseInt(m.group());
            y += y < 50 ? 2000 : 1900;
            rest = s.substring(0, s.length() - 2);
        }
        m = QUARTER.matcher(rest);
        if (m.find()) {
            int q = m.group().charAt(1) - '0';
            return YearMonth.of(y, 3 * q).atEndOfMonth();
        }
        rest = rest.replace(",", " ").replace("/", " ").replace("-", " ").replace(".", " ").strip();
        int k = -1;
        if (rest.length() >= 3) for (int i = 0; i < 12; i++) if (MON[i].equals(rest.substring(0, 3))) k = i + 1;
        if (k < 0) {
            m = NUM12.matcher(rest);
            if (m.find()) k = Integer.parseInt(m.group());
        }
        if (k >= 1 && k <= 12) return YearMonth.of(y, k).atEndOfMonth();
        return null;
    }

    /** The longest run of years going up or down by one, e.g. [2022 2021 2020 ...]; at least 3 values. */
    static boolean[] yearRun(double[] v) {
        int n = v.length;
        boolean[] ok = new boolean[n];
        if (n < 3) return ok;
        double[] st = new double[n - 1];
        for (int i = 0; i < n - 1; i++) st[i] = v[i + 1] - v[i];
        int best = 0, bi = 0, bj = 0;
        for (int dir : new int[]{1, -1}) {
            int i = 0;
            while (i <= n - 2) {
                if (st[i] == dir) {
                    int j = i;
                    while (j <= n - 2 && st[j] == dir) j++;
                    if (j - i + 1 > best) { best = j - i + 1; bi = i; bj = j; }
                    i = j;
                } else i++;
            }
        }
        if (best >= 3) for (int i = bi; i <= bj; i++) ok[i] = true;
        return ok;
    }

    /** A row of bare quarters (Q1 Q2 Q3 Q4 ...) under a row of years written once per year becomes "2019 Q1", "2019 Q2" ... */
    private static void quarterRow(double[][] num, String[][] txt) {
        int nr = txt.length, nc = nr == 0 ? 0 : txt[0].length;
        for (int r = 0; r < nr; r++) {
            boolean[] isq = new boolean[nc];
            String[] q = new String[nc];
            int cnt = 0;
            for (int c = 0; c < nc; c++) {
                q[c] = txt[r][c].replace("*", "").strip().toLowerCase(Locale.ROOT);
                isq[c] = q[c].equals("q1") || q[c].equals("q2") || q[c].equals("q3") || q[c].equals("q4");
                if (isq[c]) cnt++;
            }
            if (cnt < 3) continue;
            for (int ry = r - 1; ry >= 0; ry--) {
                double[] yv = new double[nc];
                Arrays.fill(yv, Double.NaN);
                for (int c = 0; c < nc; c++) {
                    double yn = num[ry][c];
                    if (!Double.isNaN(yn) && yn == Math.rint(yn) && yn >= 1950 && yn <= 2100) yv[c] = yn;
                    String ts = txt[ry][c].strip();
                    if (ts.length() == 4) try {
                        double yt = Double.parseDouble(ts);
                        if (yt == Math.rint(yt) && yt >= 1950 && yt <= 2100) yv[c] = yt;
                    } catch (NumberFormatException ignored) { }
                }
                boolean any = false;
                for (int c = 0; c < nc; c++) if (isq[c] && !Double.isNaN(yv[c])) any = true;
                if (!any) continue;
                double cur = Double.NaN;
                for (int c = 0; c < nc; c++) {
                    if (!Double.isNaN(yv[c])) cur = yv[c];
                    if (isq[c] && !Double.isNaN(cur)) txt[r][c] = (long) cur + " " + q[c].toUpperCase(Locale.ROOT);
                }
                break;
            }
        }
    }

    /** Years down a column and Jan..Dec across a row become monthly series (one per name between the year column and January). */
    private static MzmTable monthGrid(double[][] num, String[][] txt, boolean[][] Yok, String src, String sname) {
        int nr = txt.length, nc = txt[0].length;
        int hr = -1, c1 = -1;
        outer:
        for (int r = 0; r < nr; r++)
            for (int c = 0; c + 11 < nc; c++) {
                boolean all = true;
                for (int m = 0; m < 12 && all; m++) {
                    String t = txt[r][c + m].strip().toLowerCase(Locale.ROOT);
                    all = (t.length() >= 3 ? t.substring(0, 3) : t).equals(MON[m]);
                }
                if (all) { hr = r; c1 = c; break outer; }
            }
        if (hr < 0) return null;
        int yc = -1;
        for (int c = 0; c < c1 && yc < 0; c++) {
            int k = 0;
            for (int r = hr + 1; r < nr; r++) if (Yok[r][c]) k++;
            if (k >= 2) yc = c;
        }
        if (yc < 0) return null;
        double yr = Double.NaN;
        TreeMap<LocalDate, java.util.Map<String, Double>> byDate = new TreeMap<>();
        TreeSet<String> names = new TreeSet<>();
        for (int r = hr + 1; r < nr; r++) {
            if (Yok[r][yc]) yr = num[r][yc];
            if (Double.isNaN(yr)) continue;
            boolean all = true;
            for (int m = 0; m < 12; m++) if (!Double.isNaN(num[r][c1 + m])) all = false;
            if (all) continue;
            String nm = "";
            if (yc + 1 <= c1 - 1) {
                List<String> parts = new ArrayList<>();
                for (int c = yc + 1; c < c1; c++) parts.add(txt[r][c]);
                nm = joinLabel(parts);
            }
            if (nm.isEmpty()) nm = "value";
            names.add(nm);
            for (int m = 0; m < 12; m++) {
                LocalDate d = YearMonth.of((int) yr, m + 1).atEndOfMonth();
                byDate.computeIfAbsent(d, x -> new java.util.HashMap<>()).put(nm, num[r][c1 + m]);
            }
        }
        if (byDate.isEmpty()) return null;
        String[] labels = names.toArray(new String[0]);
        List<LocalDate> ds = new ArrayList<>();
        List<double[]> rows = new ArrayList<>();
        for (var e : byDate.entrySet()) {
            double[] row = new double[labels.length];
            boolean any = false;
            for (int j = 0; j < labels.length; j++) {
                Double v = e.getValue().get(labels[j]);
                row[j] = v == null ? Double.NaN : v;
                if (!Double.isNaN(row[j])) any = true;
            }
            if (any) { ds.add(e.getKey()); rows.add(row); }
        }
        String[] plab = new String[ds.size()];
        for (int i = 0; i < plab.length; i++) plab[i] = MacroZM.datestr(ds.get(i));
        String ttl = "";
        // first non-empty text above the header row (column by column, as Scilab orders a matrix)
        search:
        for (int c = 0; c < nc; c++)
            for (int r = 0; r < hr; r++)
                if (!txt[r][c].strip().isEmpty()) { ttl = squeeze(txt[r][c]); break search; }
        return new MzmTable(src, sname, ttl, "month grid", plab, ds.toArray(new LocalDate[0]), labels, rows.toArray(new double[0][]));
    }

    // ------------------------------------------------------------------ series names

    static String squeeze(String s) { return s.strip().replaceAll(" {2,}", " "); }

    /** Joins the non-empty header cells of one column into one name; footnote marks (trailing *) are dropped. */
    static String joinLabel(List<String> cells) {
        StringBuilder b = new StringBuilder();
        for (String c : cells) {
            String t = c == null ? "" : c.strip();
            while (t.length() > 1 && t.endsWith("*")) t = t.substring(0, t.length() - 1).strip();   // footnote marks
            if (t.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(t);
        }
        String s = squeeze(b.toString());
        while (s.length() > 1 && s.endsWith("*")) s = s.substring(0, s.length() - 1).strip();
        return s.replace("( ", "(").replace(" )", ")");
    }

    private static void addTitle(List<String> ttl, String t) { if (!ttl.contains(t)) ttl.add(t); }

    /** Names of series in a table with dates down a column. H: header rows (all columns); keep: data columns. */
    static String[] vLabels(String[][] T0, List<Integer> keep, String[] title) {
        int h0 = T0.length, nc = T0[0].length, m = keep.size();
        String[][] T = new String[h0][nc];
        for (int r = 0; r < h0; r++) for (int c = 0; c < nc; c++) T[r][c] = T0[r][c].strip();
        String[][] H = new String[h0][m], D = new String[h0][m];
        int[] rowcount = new int[h0];
        for (int r = 0; r < h0; r++) {
            for (int c = 0; c < nc; c++) if (!T[r][c].isEmpty()) rowcount[r]++;
            for (int j = 0; j < m; j++) { H[r][j] = T[r][keep.get(j)]; D[r][j] = ""; }
        }
        List<String> ttl = new ArrayList<>();
        // 0. text above a blank line that separates it from the column headers is a title (e.g. a lone "K'Million")
        int maxFull = -1;
        for (int r = 0; r < h0; r++) if (rowcount[r] > 0) maxFull = r;
        int b = -1;
        for (int r = 0; r < h0; r++) if (rowcount[r] == 0 && r < maxFull) b = r;
        if (b >= 0 && maxFull >= 0) {
            int maxCount = 0, maxLen = 0;
            for (int r = 0; r <= b; r++) {
                maxCount = Math.max(maxCount, rowcount[r]);
                for (int c = 0; c < nc; c++) maxLen = Math.max(maxLen, T[r][c].length());
            }
            if (maxCount > 1 || maxLen > 20) b = h0;
            if (b < h0) {
                for (int c = 0; c < nc; c++) for (int r = 0; r <= b; r++) if (!T[r][c].isEmpty()) addTitle(ttl, T[r][c]);
                for (int r = 0; r <= b; r++) Arrays.fill(H[r], "");
            }
        }
        // 1. sheet titles (ALL-CAPS text alone in its row) and units in brackets are not part of the names
        for (int r = 0; r < h0; r++)
            for (int j = 0; j < m; j++) {
                String t = H[r][j];
                if (t.isEmpty()) continue;
                int up = 0, lo = 0;
                for (char ch : t.toCharArray()) { if (ch >= 'A' && ch <= 'Z') up++; if (ch >= 'a' && ch <= 'z') lo++; }
                boolean isTitle = lo == 0 && up >= 10 && t.contains(" ") && rowcount[r] <= 2;
                boolean isUnit = t.startsWith("(") && t.endsWith(")");
                if (isTitle || isUnit) { addTitle(ttl, t); D[r][j] = t; H[r][j] = ""; }
            }
        // 2. blocks of columns: split at empty columns of the sheet and at data columns without any header text
        boolean[] noh = new boolean[m];
        for (int j = 0; j < m; j++) { noh[j] = true; for (int r = 0; r < h0; r++) if (!H[r][j].isEmpty()) { noh[j] = false; break; } }
        int[] blk = new int[m];
        for (int j = 0; j < m; j++) {
            boolean brk = j > 0 && ((keep.get(j) - keep.get(j - 1) > 1) || noh[j] || noh[j - 1]);
            blk[j] = j == 0 ? 1 : blk[j - 1] + (brk ? 1 : 0);
        }
        int nb = m == 0 ? 0 : blk[m - 1];
        // 3. a group header written once above a block applies to the whole block, if the rows below name the columns;
        //    when it would cover every column it says nothing about any one of them: it goes to the title
        for (int r = 0; r < h0; r++) {
            List<Integer> nz = new ArrayList<>();
            for (int j = 0; j < m; j++) if (!H[r][j].isEmpty()) nz.add(j);
            LinkedHashSet<Integer> ids = new LinkedHashSet<>();
            for (int j : nz) ids.add(blk[j]);
            for (int id : new TreeSet<>(ids)) {
                List<Integer> cb = new ArrayList<>(), nzb = new ArrayList<>();
                for (int j = 0; j < m; j++) if (blk[j] == id) cb.add(j);
                for (int j : nz) if (blk[j] == id) nzb.add(j);
                if (nzb.size() != 1 || cb.size() < 2 || r == h0 - 1) continue;
                int maxBelow = 0;
                for (int rr = r + 1; rr < h0; rr++) {
                    int k = 0;
                    for (int j : cb) if (!H[rr][j].isEmpty()) k++;
                    maxBelow = Math.max(maxBelow, k);
                }
                if (maxBelow < 2) continue;
                String t = H[r][nzb.get(0)];
                if (nb == 1 && cb.size() == m && m > 2) {
                    addTitle(ttl, t);
                    H[r][nzb.get(0)] = "";
                } else {
                    for (int j : cb) H[r][j] = t;
                }
            }
        }
        String[] labels = new String[m];
        for (int j = 0; j < m; j++) {
            List<String> col = new ArrayList<>();
            for (int r = 0; r < h0; r++) col.add(H[r][j]);
            labels[j] = joinLabel(col);
        }
        // names left empty keep their unit text: "(Exports/Total Trade) (%)"
        for (int j = 0; j < m; j++)
            if (labels[j].isEmpty()) {
                List<String> u = new ArrayList<>();
                for (int r = 0; r < h0; r++) if (D[r][j].startsWith("(")) u.add(D[r][j]);
                if (!u.isEmpty()) labels[j] = joinLabel(u);
            }
        // 4. names that came out identical get back the text removed in step 1
        for (int j = 0; j < m; j++) {
            List<Integer> dup = new ArrayList<>();
            for (int k = 0; k < m; k++) if (labels[k].equals(labels[j])) dup.add(k);
            if (dup.size() > 1 && !labels[j].isEmpty())
                for (int k : dup) {
                    List<String> col = new ArrayList<>();
                    for (int r = 0; r < h0; r++) col.add(D[r][k]);
                    String extra = joinLabel(col);
                    if (!extra.isEmpty()) labels[k] = labels[k] + " " + extra;
                }
        }
        title[0] = squeeze(String.join(" ", ttl));
        return labels;
    }

    /**
     * Names of rows in a table with periods across a row (balance of payments style). Nested items get their parent's
     * name ("Services: credit - Travel"); "of which:" is dropped. Nesting comes from the cell indent and leading blanks.
     */
    static String[] hLabels(String[][] txt, int[][] indent, List<Integer> rows, int c0, List<Integer> keep) {
        int n = rows.size();
        String[] name = new String[n];
        double[] lev = new double[n];
        Arrays.fill(name, "");
        for (int i = 0; i < n; i++) {
            int r = rows.get(i);
            List<Integer> c = new ArrayList<>();
            for (int cc = 0; cc < c0; cc++) if (!txt[r][cc].strip().isEmpty()) c.add(cc);
            if (c.isEmpty()) continue;
            // "AA | Crop and animal production": skip a short code column
            if (c.size() > 1) {
                String t1 = txt[r][c.get(0)].strip();
                boolean isCode = !t1.contains(" ") && (t1.length() <= 4 || NUMERIC_CODE.matcher(t1).matches());
                if (isCode && txt[r][c.get(1)].strip().length() > t1.length()) c = c.subList(1, c.size());
            }
            String raw = txt[r][c.get(0)];
            String t = raw.strip();
            int lead = 0;
            while (lead < raw.length() && raw.charAt(lead) == ' ') lead++;
            if (lead == raw.length()) lead = 0;
            lev[i] = Math.max(indent[r][c.get(0)], lead / 2.0) + 2 * c.get(0);
            String lt = t.toLowerCase(Locale.ROOT);
            if (lt.startsWith("of which:")) t = t.substring(9).strip();
            else if (lt.startsWith("of which")) t = t.substring(8).strip();
            t = t.replace("*", "");
            name[i] = squeeze(t);
        }
        double minlev = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) if (!name[i].isEmpty()) minlev = Math.min(minlev, lev[i]);
        boolean[] section = new boolean[n], coded = new boolean[n];
        for (int i = 0; i < n; i++) {
            section[i] = SECTION.matcher(name[i]).matches();
            coded[i] = CODED.matcher(name[i]).matches();
        }
        String[] full = name.clone();
        for (int i = 0; i < n; i++) {
            if (name[i].isEmpty() || coded[i]) continue;
            int top = -1;
            double cur = lev[i];
            for (int j = i - 1; j >= 0; j--) {
                if (name[j].isEmpty()) continue;
                if (lev[j] < cur) {
                    if (lev[j] <= minlev || section[j]) break;
                    top = j;
                    cur = lev[j];
                }
            }
            if (top >= 0) full[i] = name[top] + " - " + name[i];
        }
        String[] labels = new String[keep.size()];
        for (int j = 0; j < keep.size(); j++) {
            labels[j] = "";
            int i = rows.indexOf(keep.get(j));
            if (i >= 0) labels[j] = full[i];
        }
        return labels;
    }
}
