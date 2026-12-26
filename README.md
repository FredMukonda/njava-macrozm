# njava-macrozm

**MacroZM: Bank of Zambia and Zambia Statistics Agency data**, a package for [NJava](https://github.com/FredMukonda), the pure-Java econometrics platform.

Reads the statistics of www.boz.zm and www.zamstats.gov.zm (fortnightly statistics, exchange rates, inflation, interest rates, balance of payments, GDP, trade, copper) into clean time-series tables. The Java version of the Scilab toolbox macrozm.

## Install

In the NJava Workbench (or the `njava` console), type:

```java
xenoInstall("macrozm");
```

NJava downloads this repository, puts it in `NJava\library\macrozm` and loads it.
A given release: `xenoInstall("macrozm@1.0.0")`. Later: `update("macrozm")`, `uninstall("macrozm")`, `packageHelp("macrozm")`.

## Examples

- `macrozm_boz`: open it with `/open library/macrozm/examples/macrozm_boz.jsh`
- `macrozm_zamstats`: open it with `/open library/macrozm/examples/macrozm_zamstats.jsh`

## Zambian data: MacroZM (njava.macrozm)

The Java version of the Scilab toolbox macrozm. It reads Bank of Zambia statistics (www.boz.zm) and Zambia
Statistics Agency spreadsheets (www.zamstats.gov.zm) straight from the websites and turns any sheet into a clean
time-series table: the time axis is found by itself (a date column, a row of periods such as "2026 Q2", runs of
years, or a year x month grid), series names are built from the header cells (merged headers, nested rows such
as "Services: credit - Travel"), and newest-first tables are turned round. Downloaded files are kept in
~/.njava/macrozm. Needs no Excel: the .xlsx reader is pure Java.

When the ZamStats website is down, `MacroZM.zamstats(...)` says so and uses the newest copy saved in ~/.njava/macrozm. If there is
none, it says where to put a workbook of your own.

```java
MacroZM.categories();                                    // what BoZ publishes
MzmFiles rel = MacroZM.releases("Balance of Payment");  // files of one category, newest first
MacroZM.highlights();                                    // latest fortnightly highlights
MzmTable r   = MacroZM.avgrates("all");                  // daily average exchange rates (kept in a local archive)
MzmTable fx  = MacroZM.fortnightly("K-USD Exchange Rates");
MzmTable cpi = MacroZM.fortnightly("Inflation");         // forgiving sheet names: "T-bill", "money supply", "reer" ...
MzmTable bop = MacroZM.get("Balance of Payment", "", "BPM6 Analytical Quarterly");
MzmTable q   = MacroZM.zamstats("qgdp", "constant");     // ZamStats: qgdp, gdp, trade, copper, copper monthly ...
fx.show("mid-rate");  fx.range("2020", "").plot("Bank of Zambia Rates Mid-rate");
MzmTable dep = fx.select("Bank of Zambia Rates Mid-rate").monthly().pctChange(12);
MzmTable both = MzmTable.merge(dep, cpi.select("Annual Inflation Rates (%) Total"));
Table t = both.table();                                  // a Tablesaw table for the rest of NJava
```

The Scilab names work too (`mzm_fortnightly("Inflation")`, `mzm_show(t, "USD")`, `mzm_plot(t, "mid-rate")` ...).
Demos: `macrozm_boz`, `macrozm_zamstats`.

## For the author: changing the package

1. Edit the sources in `src/njava/macrozm/`.
2. Build `jar/macrozm.jar`: `build.bat` (Windows; it finds NJava next to this folder or one level up, or set `NJAVA`), or in NJava: `njava.Pkg.build("C:/.../njava-macrozm")`.
3. Raise `Version` in `DESCRIPTION`, commit and push. To publish a release, create the tag `v<version>` on GitHub.
