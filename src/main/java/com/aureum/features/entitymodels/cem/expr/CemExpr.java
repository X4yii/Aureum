package com.aureum.features.entitymodels.cem.expr;

@FunctionalInterface
public interface CemExpr {
    double eval(CemEvalState state);

    default boolean isConstant() {
        return false;
    }

    static CemExpr constant(double value) {
        return new ConstantExpr(value);
    }

    final class ConstantExpr implements CemExpr {
        private final double value;

        ConstantExpr(double value) {
            this.value = value;
        }

        @Override
        public double eval(CemEvalState state) {
            return value;
        }

        @Override
        public boolean isConstant() {
            return true;
        }
    }
}
