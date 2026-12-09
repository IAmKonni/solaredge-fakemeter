package rocks.konrath.fakemeter.model;

import java.util.Map;

/**
 * Complete, consistent set of values served to the inverter. Values that are not delivered via
 * MQTT are derived from the available ones (or from nominal values).
 *
 * <p>Units: W, var, VA, V, A, Hz, kWh. Positive active power = import from grid.
 */
public final class MeterValues {

    private static final double SQRT3 = Math.sqrt(3);

    public double powerTotal;
    public final double[] power = new double[3];
    public final double[] voltage = new double[3];
    public double voltageLnAverage;
    /** L1-L2, L2-L3, L3-L1 */
    public final double[] voltageLl = new double[3];
    public double voltageLlAverage;
    public final double[] current = new double[3];
    public double frequency;

    public double importEnergy;
    public double exportEnergy;
    public final double[] importEnergyPhase = new double[3];
    public final double[] exportEnergyPhase = new double[3];
    /** import - export */
    public double netEnergy;
    public final double[] netEnergyPhase = new double[3];

    public double reactiveEnergy;
    public final double[] reactiveEnergyPhase = new double[3];
    public double apparentEnergy;
    public final double[] apparentEnergyPhase = new double[3];

    public double powerFactor;
    public final double[] powerFactorPhase = new double[3];
    public double reactivePower;
    public final double[] reactivePowerPhase = new double[3];
    public double apparentPower;
    public final double[] apparentPowerPhase = new double[3];

    private static final Quantity[] P = {Quantity.POWER_L1, Quantity.POWER_L2, Quantity.POWER_L3};
    private static final Quantity[] U = {Quantity.VOLTAGE_L1, Quantity.VOLTAGE_L2, Quantity.VOLTAGE_L3};
    private static final Quantity[] ULL = {Quantity.VOLTAGE_L12, Quantity.VOLTAGE_L23, Quantity.VOLTAGE_L31};
    private static final Quantity[] I = {Quantity.CURRENT_L1, Quantity.CURRENT_L2, Quantity.CURRENT_L3};
    private static final Quantity[] EI = {Quantity.IMPORT_ENERGY_L1, Quantity.IMPORT_ENERGY_L2, Quantity.IMPORT_ENERGY_L3};
    private static final Quantity[] EE = {Quantity.EXPORT_ENERGY_L1, Quantity.EXPORT_ENERGY_L2, Quantity.EXPORT_ENERGY_L3};
    private static final Quantity[] PF = {Quantity.POWER_FACTOR_L1, Quantity.POWER_FACTOR_L2, Quantity.POWER_FACTOR_L3};
    private static final Quantity[] Q = {Quantity.REACTIVE_POWER_L1, Quantity.REACTIVE_POWER_L2, Quantity.REACTIVE_POWER_L3};
    private static final Quantity[] S = {Quantity.APPARENT_POWER_L1, Quantity.APPARENT_POWER_L2, Quantity.APPARENT_POWER_L3};

    public static MeterValues compute(Map<Quantity, Double> raw, double nominalVoltage, double nominalFrequency) {
        MeterValues v = new MeterValues();

        // --- voltages
        for (int i = 0; i < 3; i++) {
            v.voltage[i] = raw.getOrDefault(U[i], nominalVoltage);
        }
        v.voltageLnAverage = avg(v.voltage);
        for (int i = 0; i < 3; i++) {
            double a = v.voltage[i];
            double b = v.voltage[(i + 1) % 3];
            // phase-to-phase voltage for a 120° displaced system
            v.voltageLl[i] = raw.getOrDefault(ULL[i], Math.sqrt(a * a + b * b + a * b));
        }
        v.voltageLlAverage = raw.containsKey(ULL[0]) || raw.containsKey(ULL[1]) || raw.containsKey(ULL[2])
                ? avg(v.voltageLl)
                : v.voltageLnAverage * SQRT3;
        v.frequency = raw.getOrDefault(Quantity.FREQUENCY, nominalFrequency);

        // --- active power
        Double total = raw.get(Quantity.POWER_TOTAL);
        double knownSum = 0;
        int missing = 0;
        for (int i = 0; i < 3; i++) {
            Double p = raw.get(P[i]);
            if (p == null) {
                missing++;
            } else {
                knownSum += p;
                v.power[i] = p;
            }
        }
        if (missing > 0 && total != null) {
            // distribute the remaining power evenly over the phases that are not measured
            double share = (total - knownSum) / missing;
            for (int i = 0; i < 3; i++) {
                if (!raw.containsKey(P[i])) {
                    v.power[i] = share;
                }
            }
        }
        v.powerTotal = total != null ? total : sum(v.power);

        // --- current, apparent, reactive, power factor per phase
        for (int i = 0; i < 3; i++) {
            double p = v.power[i];
            double u = v.voltage[i];
            Double iRaw = raw.get(I[i]);
            Double sRaw = raw.get(S[i]);
            Double qRaw = raw.get(Q[i]);

            double s;
            if (sRaw != null) {
                s = Math.abs(sRaw);
            } else if (qRaw != null) {
                s = Math.hypot(p, qRaw);
            } else if (iRaw != null) {
                s = Math.max(Math.abs(p), u * Math.abs(iRaw));
            } else {
                s = Math.abs(p);
            }
            v.apparentPowerPhase[i] = s;
            v.current[i] = iRaw != null ? Math.abs(iRaw) : (u > 0 ? s / u : 0);
            v.reactivePowerPhase[i] = qRaw != null ? qRaw
                    : (sRaw != null ? Math.sqrt(Math.max(0, s * s - p * p)) : 0);
            v.powerFactorPhase[i] = clampPf(raw.getOrDefault(PF[i], s > 0 ? p / s : 1.0));
        }
        v.reactivePower = raw.getOrDefault(Quantity.REACTIVE_POWER, sum(v.reactivePowerPhase));
        v.apparentPower = Math.abs(raw.getOrDefault(Quantity.APPARENT_POWER, sum(v.apparentPowerPhase)));
        v.powerFactor = clampPf(raw.getOrDefault(Quantity.POWER_FACTOR,
                v.apparentPower > 0 ? v.powerTotal / v.apparentPower : 1.0));

        // --- energies
        v.importEnergy = energyTotal(raw, Quantity.IMPORT_ENERGY, EI);
        v.exportEnergy = energyTotal(raw, Quantity.EXPORT_ENERGY, EE);
        for (int i = 0; i < 3; i++) {
            v.importEnergyPhase[i] = raw.getOrDefault(EI[i], v.importEnergy / 3);
            v.exportEnergyPhase[i] = raw.getOrDefault(EE[i], v.exportEnergy / 3);
            v.netEnergyPhase[i] = v.importEnergyPhase[i] - v.exportEnergyPhase[i];
        }
        v.netEnergy = v.importEnergy - v.exportEnergy;

        v.reactiveEnergy = raw.getOrDefault(Quantity.REACTIVE_ENERGY, 0.0);
        v.apparentEnergy = raw.getOrDefault(Quantity.APPARENT_ENERGY, 0.0);
        for (int i = 0; i < 3; i++) {
            v.reactiveEnergyPhase[i] = v.reactiveEnergy / 3;
            v.apparentEnergyPhase[i] = v.apparentEnergy / 3;
        }
        return v;
    }

    private static double energyTotal(Map<Quantity, Double> raw, Quantity total, Quantity[] phases) {
        Double t = raw.get(total);
        if (t != null) {
            return t;
        }
        if (raw.containsKey(phases[0]) && raw.containsKey(phases[1]) && raw.containsKey(phases[2])) {
            return raw.get(phases[0]) + raw.get(phases[1]) + raw.get(phases[2]);
        }
        return 0;
    }

    private static double clampPf(double pf) {
        if (Double.isNaN(pf)) {
            return 1.0;
        }
        return Math.max(-1.0, Math.min(1.0, pf));
    }

    private static double sum(double[] a) {
        return a[0] + a[1] + a[2];
    }

    private static double avg(double[] a) {
        return sum(a) / 3;
    }
}
