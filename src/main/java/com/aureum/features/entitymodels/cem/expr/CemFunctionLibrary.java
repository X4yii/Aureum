package com.aureum.features.entitymodels.cem.expr;

import java.util.List;

public final class CemFunctionLibrary {
    private CemFunctionLibrary() {
    }

    public static double deterministicRandom(double seed) {
        long bits = Double.doubleToRawLongBits(seed);
        bits = (bits ^ (bits >>> 30)) * 0xBF58476D1CE4E5B9L;
        bits = (bits ^ (bits >>> 27)) * 0x94D049BB133111EBL;
        bits ^= (bits >>> 31);
        return (bits >>> 11) * 0x1.0p-53;
    }

    static CemExpr build(String fn, List<CemExpr> args) throws CemBindException {
        int n = args.size();
        boolean pure = true;
        CemExpr expr = switch (fn) {
            case "sin" -> { requireArity(fn, n, 1, 1); yield s -> Math.sin(args.get(0).eval(s)); }
            case "cos" -> { requireArity(fn, n, 1, 1); yield s -> Math.cos(args.get(0).eval(s)); }
            case "tan" -> { requireArity(fn, n, 1, 1); yield s -> Math.tan(args.get(0).eval(s)); }
            case "asin" -> { requireArity(fn, n, 1, 1); yield s -> Math.asin(args.get(0).eval(s)); }
            case "acos" -> { requireArity(fn, n, 1, 1); yield s -> Math.acos(args.get(0).eval(s)); }
            case "atan" -> { requireArity(fn, n, 1, 1); yield s -> Math.atan(args.get(0).eval(s)); }
            case "atan2" -> { requireArity(fn, n, 2, 2); yield s -> Math.atan2(args.get(0).eval(s), args.get(1).eval(s)); }
            case "torad" -> { requireArity(fn, n, 1, 1); yield s -> Math.toRadians(args.get(0).eval(s)); }
            case "todeg" -> { requireArity(fn, n, 1, 1); yield s -> Math.toDegrees(args.get(0).eval(s)); }
            case "abs" -> { requireArity(fn, n, 1, 1); yield s -> Math.abs(args.get(0).eval(s)); }
            case "floor" -> { requireArity(fn, n, 1, 1); yield s -> Math.floor(args.get(0).eval(s)); }
            case "ceil" -> { requireArity(fn, n, 1, 1); yield s -> Math.ceil(args.get(0).eval(s)); }
            case "round" -> { requireArity(fn, n, 1, 1); yield s -> Math.round(args.get(0).eval(s)); }
            case "signum" -> { requireArity(fn, n, 1, 1); yield s -> Math.signum(args.get(0).eval(s)); }
            case "log" -> { requireArity(fn, n, 1, 1); yield s -> Math.log(args.get(0).eval(s)); }
            case "exp" -> { requireArity(fn, n, 1, 1); yield s -> Math.exp(args.get(0).eval(s)); }
            case "frac" -> {
                requireArity(fn, n, 1, 1);
                yield s -> {
                    double v = args.get(0).eval(s);
                    return v - Math.floor(v);
                };
            }
            case "fmod" -> {
                requireArity(fn, n, 2, 2);
                yield s -> {
                    double x = args.get(0).eval(s);
                    double y = args.get(1).eval(s);
                    return x - y * Math.floor(x / y);
                };
            }
            case "sqrt" -> { requireArity(fn, n, 1, 1); yield s -> Math.sqrt(args.get(0).eval(s)); }
            case "pow" -> { requireArity(fn, n, 2, 2); yield s -> Math.pow(args.get(0).eval(s), args.get(1).eval(s)); }
            case "random" -> {
                requireArity(fn, n, 0, 1);
                if (n == 1) {
                    yield s -> deterministicRandom(args.get(0).eval(s));
                }
                pure = false;
                yield s -> Math.random();
            }
            case "min" -> {
                requireArity(fn, n, 2, 64);
                CemExpr[] arr = args.toArray(new CemExpr[0]);
                yield s -> {
                    double m = arr[0].eval(s);
                    for (int i = 1; i < arr.length; i++) {
                        m = Math.min(m, arr[i].eval(s));
                    }
                    return m;
                };
            }
            case "max" -> {
                requireArity(fn, n, 2, 64);
                CemExpr[] arr = args.toArray(new CemExpr[0]);
                yield s -> {
                    double m = arr[0].eval(s);
                    for (int i = 1; i < arr.length; i++) {
                        m = Math.max(m, arr[i].eval(s));
                    }
                    return m;
                };
            }
            case "clamp" -> {
                requireArity(fn, n, 3, 3);
                yield s -> clamp(args.get(0).eval(s), args.get(1).eval(s), args.get(2).eval(s));
            }
            case "lerp" -> {
                requireArity(fn, n, 3, 3);
                yield s -> {
                    double k = args.get(0).eval(s);
                    double a = args.get(1).eval(s);
                    double b = args.get(2).eval(s);
                    return a + (b - a) * k;
                };
            }
            case "smooth" -> {
                requireArity(fn, n, 2, 4);
                pure = false;
                if (n == 4) {
                    yield s -> s.smooth((int) Math.round(args.get(0).eval(s)), args.get(1).eval(s), args.get(2).eval(s), args.get(3).eval(s));
                } else if (n == 3) {
                    yield s -> {
                        double fade = args.get(2).eval(s);
                        return s.smooth((int) Math.round(args.get(0).eval(s)), args.get(1).eval(s), fade, fade);
                    };
                }
                yield s -> s.smooth((int) Math.round(args.get(0).eval(s)), args.get(1).eval(s), 1.0, 1.0);
            }
            case "if", "ifb" -> {
                requireArity(fn, n, 3, 64);
                if ((n & 1) == 0) {
                    throw new CemBindException("Function 'if' requires an odd number of arguments");
                }
                CemExpr[] arr = args.toArray(new CemExpr[0]);
                yield s -> {
                    for (int i = 0; i + 1 < arr.length; i += 2) {
                        double cond = arr[i].eval(s);
                        if (cond != 0.0 && !Double.isNaN(cond)) {
                            return arr[i + 1].eval(s);
                        }
                    }
                    return arr[arr.length - 1].eval(s);
                };
            }
            case "between" -> {
                requireArity(fn, n, 3, 3);
                yield s -> {
                    double x = args.get(0).eval(s);
                    double lo = args.get(1).eval(s);
                    double hi = args.get(2).eval(s);
                    return (x >= lo && x <= hi) ? 1.0 : 0.0;
                };
            }
            case "equals" -> {
                requireArity(fn, n, 3, 3);
                yield s -> Math.abs(args.get(0).eval(s) - args.get(1).eval(s)) <= args.get(2).eval(s) ? 1.0 : 0.0;
            }
            case "in" -> {
                requireArity(fn, n, 2, 64);
                CemExpr[] arr = args.toArray(new CemExpr[0]);
                yield s -> {
                    double x = arr[0].eval(s);
                    for (int i = 1; i < arr.length; i++) {
                        if (Math.abs(x - arr[i].eval(s)) < 1e-6) {
                            return 1.0;
                        }
                    }
                    return 0.0;
                };
            }
            case "print", "printb" -> {
                requireArity(fn, n, 3, 3);
                yield args.get(2);
            }
            default -> throw new CemBindException("Unknown CEM function: " + fn);
        };

        if (pure && allConstant(args)) {
            return CemExpr.constant(expr.eval(null));
        }
        return expr;
    }

    private static boolean allConstant(List<CemExpr> args) {
        for (int i = 0, n = args.size(); i < n; i++) {
            if (!args.get(i).isConstant()) {
                return false;
            }
        }
        return true;
    }

    private static void requireArity(String fn, int actual, int min, int max) throws CemBindException {
        if (actual < min || actual > max) {
            throw new CemBindException("Function '" + fn + "' expects " + min + ".." + max + " args, got " + actual);
        }
    }

    private static double clamp(double v, double lo, double hi) {
        if (Double.isNaN(v)) {
            return v;
        }
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
