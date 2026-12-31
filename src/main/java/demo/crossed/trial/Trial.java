package demo.crossed.trial;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A real trial, read from a table with the columns time, event and arm. It stays in memory only while it is looked at. */
public record Trial(String[] arms, double[][] time, int[][] event) {

    /** @param control the name of the control arm, or null to guess it */
    public static Trial read(String text, String control) {
        String[] lines = text.strip().split("\\R");
        if (text.isBlank() || lines.length < 2) {
            throw new IllegalArgumentException("The file is empty. It needs a first line with the names time,event,arm and a line for each patient");
        }
        String first = lines[0].replace("\uFEFF", "");
        String mark = first.contains("\t") ? "\t" : first.contains(";") ? ";" : ",";
        List<String> names = Arrays.stream(first.split(mark, -1)).map(Trial::plain).map(String::toLowerCase).toList();
        int time = names.indexOf("time");
        int event = names.indexOf("event");
        int arm = names.indexOf("arm");
        if (time < 0 || event < 0 || arm < 0) {
            throw new IllegalArgumentException("The first line must name the columns time, event and arm. It has: " + String.join(", ", names));
        }
        var found = new ArrayList<String>();
        var times = List.of(new ArrayList<Double>(), new ArrayList<Double>());
        var events = List.of(new ArrayList<Integer>(), new ArrayList<Integer>());
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isBlank()) {
                continue;
            }
            String[] cells = lines[i].split(mark, -1);
            if (cells.length != names.size()) {
                throw new IllegalArgumentException("Line " + (i + 1) + " has " + cells.length + " columns instead of " + names.size());
            }
            double t;
            try {
                t = Double.parseDouble(mark.equals(";") ? plain(cells[time]).replace(',', '.') : plain(cells[time]));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Line " + (i + 1) + ": the time is not a number");
            }
            if (!(t >= 0 && t < 1e9)) {
                throw new IllegalArgumentException("Line " + (i + 1) + ": the time must be 0 or more");
            }
            int e = switch (plain(cells[event]).toLowerCase()) {
                case "1", "1.0", "true" -> 1;
                case "0", "0.0", "false" -> 0;
                default -> throw new IllegalArgumentException("Line " + (i + 1) + ": the event must be 1 (happened) or 0 (censored)");
            };
            String name = plain(cells[arm]);
            if (!found.contains(name)) {
                if (found.size() == 2) {
                    throw new IllegalArgumentException("Line " + (i + 1) + ": a third arm. The file must have two arms");
                }
                found.add(name);
            }
            times.get(found.indexOf(name)).add(t);
            events.get(found.indexOf(name)).add(e);
        }
        if (found.size() != 2) {
            throw new IllegalArgumentException("The file must have two arms; it has " + found.size());
        }
        if (control != null && !control.isBlank() && !found.contains(control)) {
            throw new IllegalArgumentException("There is no arm with the name given for control");
        }
        int zero = control != null && !control.isBlank() ? found.indexOf(control) : looksLikeControl(found.get(1)) && !looksLikeControl(found.get(0)) ? 1 : 0;
        var arms = new String[2];
        var t = new double[2][];
        var d = new int[2][];
        for (int i = 0; i < 2; i++) {
            int from = i == 0 ? zero : 1 - zero;
            arms[i] = found.get(from);
            t[i] = times.get(from).stream().mapToDouble(x -> x).toArray();
            d[i] = events.get(from).stream().mapToInt(x -> x).toArray();
            int happened = Arrays.stream(d[i]).sum();
            if (t[i].length <= Smoother.LEFT || t[i].length > Design.MOST) {
                throw new IllegalArgumentException("Each arm needs between " + (Smoother.LEFT + 1) + " and " + Design.MOST + " patients; one has " + t[i].length);
            }
            if (happened < 5) {
                throw new IllegalArgumentException("Each arm needs at least 5 events; one has " + happened);
            }
        }
        return new Trial(arms, t, d);
    }

    private static boolean looksLikeControl(String name) {
        String s = name.toLowerCase();
        return s.equals("0") || s.startsWith("control") || s.startsWith("placebo") || s.startsWith("standard") || s.equals("soc") || s.equals("c");
    }

    private static String plain(String cell) {
        String s = cell.strip();
        return s.length() > 1 && s.startsWith("\"") && s.endsWith("\"") ? s.substring(1, s.length() - 1).strip() : s;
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
        Fit censoring = censored < 5 ? new Fit(1, latest() * 1e4, 1, 1, 1) : Fit.of(all, lost);
        return Design.proportional(time[0].length, time[1].length, fit.shape(), fit.scale(), fit.ratio(), censoring.shape(), censoring.scale(), latest(), step());
    }

    /** 0.1 in the study, whose curves reach about 100; so a thousandth of the time here. */
    double step() {
        double raw = latest() / 1000;
        double ten = Math.pow(10, Math.floor(Math.log10(raw)));
        return raw / ten < 2 ? ten : raw / ten < 5 ? 2 * ten : 5 * ten;
    }
}
