package demo.crossed.trial;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A real trial, read from a table with a line for each patient. It stays in memory only while it is looked at.
 *
 * @param all names of the arms in the table; two of them are compared
 * @param endpoints in the table, if it is an ADTTE data set with several
 * @param endpoint the one that was read, or null
 * @param note how the columns were understood
 */
public record Trial(String[] arms, double[][] time, int[][] event, List<String> all, List<String> endpoints, String endpoint, String note) {

    private static final List<String> TIMES = List.of("time", "aval", "tte", "survtime", "futime");
    private static final List<String> EVENTS = List.of("event", "status", "cnsr", "censor", "censored");
    private static final List<String> ARMS = List.of("arm", "trt01p", "trtp", "trt01a", "trta", "treatment", "trt", "group", "armcd");

    /** @param control the name of the control arm, or null to guess it */
    public static Trial read(String text, String control) {
        return read(text, control, null, null);
    }

    /**
     * @param treated the name of the other arm, or null for the first that is not control
     * @param endpoint of an ADTTE data set (PARAMCD), or null for the first
     */
    public static Trial read(String text, String control, String treated, String endpoint) {
        String[] lines = text.strip().split("\\R");
        if (text.isBlank() || lines.length < 2) {
            throw new IllegalArgumentException("The file is empty. It needs a first line with the names time,event,arm and a line for each patient");
        }
        String first = lines[0].replace("\uFEFF", "");
        char mark = first.contains("\t") ? '\t' : first.contains(";") ? ';' : ',';
        List<String> names = cells(first, mark).stream().map(String::toLowerCase).toList();
        int time = find(names, TIMES);
        int event = find(names, EVENTS);
        int arm = find(names, ARMS);
        if (time < 0 || event < 0 || arm < 0) {
            throw new IllegalArgumentException("The first line must name the columns time, event and arm, or AVAL, CNSR and TRT01P as in ADTTE. It has: " + String.join(", ", names));
        }
        boolean censoring = names.get(event).startsWith("c");
        int parameter = names.indexOf("paramcd");
        var rows = new ArrayList<List<String>>();
        var numbers = new ArrayList<Integer>();
        var endpoints = new ArrayList<String>();
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isBlank()) {
                continue;
            }
            List<String> cells = cells(lines[i], mark);
            if (cells.size() != names.size()) {
                throw new IllegalArgumentException("Line " + (i + 1) + " has " + cells.size() + " columns instead of " + names.size());
            }
            rows.add(cells);
            numbers.add(i + 1);
            if (parameter >= 0 && !endpoints.contains(cells.get(parameter))) {
                endpoints.add(cells.get(parameter));
            }
        }
        String wanted = parameter < 0 ? null : given(endpoint) ? endpoint : endpoints.getFirst();
        if (parameter >= 0 && !endpoints.contains(wanted)) {
            throw new IllegalArgumentException("There is no endpoint (PARAMCD) with the name " + wanted);
        }
        if (parameter >= 0) {
            for (int i = rows.size() - 1; i >= 0; i--) {
                if (!rows.get(i).get(parameter).equals(wanted)) {
                    rows.remove(i);
                    numbers.remove(i);
                }
            }
        }
        // R writes the status also as 1 for censored and 2 for an event
        boolean two = names.get(event).equals("status") && rows.stream().allMatch(r -> r.get(event).matches("[12]")) && rows.stream().anyMatch(r -> r.get(event).equals("2"));
        var found = new ArrayList<String>();
        for (List<String> row : rows) {
            if (!found.contains(row.get(arm))) {
                found.add(row.get(arm));
            }
        }
        if (found.size() < 2 || found.size() > 20) {
            throw new IllegalArgumentException("The file must have two arms; it has " + found.size());
        }
        if (given(control) && !found.contains(control) || given(treated) && !found.contains(treated)) {
            throw new IllegalArgumentException("There is no arm with the name given for control or treated");
        }
        String zero = given(control) ? control : found.stream().filter(a -> !a.equals(treated) && looksLikeControl(a)).findFirst().orElse(found.stream().filter(a -> !a.equals(treated)).findFirst().orElseThrow());
        String one = given(treated) && !treated.equals(zero) ? treated : found.stream().filter(a -> !a.equals(zero)).findFirst().orElseThrow();
        var times = List.of(new ArrayList<Double>(), new ArrayList<Double>());
        var events = List.of(new ArrayList<Integer>(), new ArrayList<Integer>());
        for (int i = 0; i < rows.size(); i++) {
            List<String> cells = rows.get(i);
            String line = "Line " + numbers.get(i);
            double t;
            try {
                t = Double.parseDouble(mark == ';' ? cells.get(time).replace(',', '.') : cells.get(time));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(line + ": the time is not a number");
            }
            if (!(t >= 0 && t < 1e9)) {
                throw new IllegalArgumentException(line + ": the time must be 0 or more");
            }
            int e = code(cells.get(event).toLowerCase(), censoring, two, line);
            String name = cells.get(arm);
            if (name.equals(zero) || name.equals(one)) {
                times.get(name.equals(zero) ? 0 : 1).add(t);
                events.get(name.equals(zero) ? 0 : 1).add(e);
            }
        }
        var t = new double[2][];
        var d = new int[2][];
        for (int i = 0; i < 2; i++) {
            t[i] = times.get(i).stream().mapToDouble(x -> x).toArray();
            d[i] = events.get(i).stream().mapToInt(x -> x).toArray();
            int happened = Arrays.stream(d[i]).sum();
            if (t[i].length <= Smoother.LEFT || t[i].length > Design.MOST) {
                throw new IllegalArgumentException("Each arm needs between " + (Smoother.LEFT + 1) + " and " + Design.MOST + " patients; one has " + t[i].length);
            }
            if (happened < 5) {
                throw new IllegalArgumentException("Each arm needs at least 5 events; one has " + happened);
            }
        }
        String note = "Read " + names.get(time).toUpperCase() + " as the time, " + names.get(event).toUpperCase() + " = " + (censoring ? "0" : two ? "2" : "1") + " as an event, and " + names.get(arm).toUpperCase() + " as the arm."
                + (wanted == null ? "" : " Endpoint " + wanted + ".");
        return new Trial(new String[] {zero, one}, t, d, List.copyOf(found), List.copyOf(endpoints), wanted, note);
    }

    private static boolean given(String name) {
        return name != null && !name.isBlank();
    }

    private static int find(List<String> names, List<String> known) {
        return known.stream().mapToInt(names::indexOf).filter(i -> i >= 0).findFirst().orElse(-1);
    }

    /** 1 if the event happened. In CNSR of ADTTE, 0 is an event, and every larger number a reason for censoring. */
    private static int code(String cell, boolean censoring, boolean two, String line) {
        if (censoring) {
            if (cell.matches("\\d+(\\.0+)?")) {
                return Double.parseDouble(cell) == 0 ? 1 : 0;
            }
            throw new IllegalArgumentException(line + ": the censoring must be 0 (event) or a number above 0 (censored)");
        }
        if (two) {
            return cell.equals("2") ? 1 : 0;
        }
        return switch (cell) {
            case "1", "1.0", "true" -> 1;
            case "0", "0.0", "false" -> 0;
            default -> throw new IllegalArgumentException(line + ": the event must be 1 (happened) or 0 (censored)");
        };
    }

    /** The cells of a line; quotation marks may hold the separator. */
    static List<String> cells(String line, char mark) {
        var cells = new ArrayList<String>();
        var cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cell.append(c);
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (c == mark && !quoted) {
                cells.add(cell.toString().strip());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString().strip());
        return cells;
    }

    private static boolean looksLikeControl(String name) {
        String s = name.toLowerCase();
        return s.equals("0") || s.startsWith("control") || s.startsWith("placebo") || s.startsWith("standard") || s.equals("soc") || s.equals("c");
    }

    /** The strength of the crossing, as {@link Simulation.Batch#strength} has it for the simulated trials of the design. */
    public double strength(Smoother.Curve control, Smoother.Curve treated, Design design) {
        var marks = new double[2][Simulation.MARKS];
        for (int arm = 0; arm < 2; arm++) {
            double[] sorted = time[arm].clone();
            Arrays.sort(sorted);
            for (int k = 0; k < Simulation.MARKS; k++) {
                int risk = (k + 1) * Simulation.riskStep(design);
                marks[arm][k] = risk <= sorted.length ? sorted[sorted.length - risk] : -1;
            }
        }
        return Crossing.strength(new double[] {control.end(), treated.end()}, marks, (arm, t) -> Crossing.at(arm == 0 ? control : treated, t));
    }

    public double latest() {
        return Math.max(Arrays.stream(time[0]).max().orElse(0), Arrays.stream(time[1]).max().orElse(0));
    }

    /** Trials like this one if the hazards were proportional: Weibull times fitted to both arms, and to the censoring. */
    public Design proportional(Fit fit) {
        Fit censoring = censoring();
        return Design.proportional(time[0].length, time[1].length, fit.shape(), fit.scale(), fit.ratio(), censoring.shape(), censoring.scale(), latest(), step());
    }

    /** The same, without a shape for the hazards: steps fitted to both arms. */
    public Design proportional(Fit.Free fit) {
        Fit censoring = censoring();
        return Design.changing(time[0].length, time[1].length, 1, 1, fit.steps(), new Design.Effect(fit.ratio(), fit.ratio(), 0), censoring.shape(), censoring.scale(), latest(), step());
    }

    private Fit censoring() {
        var lost = new int[1][];
        var all = new double[1][time[0].length + time[1].length];
        lost[0] = new int[all[0].length];
        int censored = 0;
        for (int arm = 0, k = 0; arm < 2; arm++) {
            for (int i = 0; i < time[arm].length; i++, k++) {
                all[0][k] = time[arm][i];
                lost[0][k] = 1 - event[arm][i];
                censored += lost[0][k];
            }
        }
        return censored < 5 ? new Fit(1, latest() * 1e4, 1, 1, 1) : Fit.of(all, lost);
    }

    /** 0.1 in the study, whose curves reach about 100; so a thousandth of the time here. */
    double step() {
        double raw = latest() / 1000;
        double ten = Math.pow(10, Math.floor(Math.log10(raw)));
        return raw / ten < 2 ? ten : raw / ten < 5 ? 2 * ten : 5 * ten;
    }
}
