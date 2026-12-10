package com.aureum.features.entitymodels.cem.expr;

import com.aureum.features.entitymodels.cem.expr.CemExpressionLexer.Token;
import com.aureum.features.entitymodels.cem.expr.CemExpressionLexer.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class CemExpressionCompiler {
    private static final int MAX_RECURSION_DEPTH = 64;

    private CemExpressionCompiler() {
    }

    public static CemExpr compile(String source, CemSymbolResolver resolver) throws CemBindException {
        if (source == null || source.isBlank()) {
            throw new CemBindException("Empty CEM expression");
        }
        List<Token> tokens = CemExpressionLexer.tokenize(source);
        Parser parser = new Parser(tokens, resolver);
        CemExpr expr = parser.parseOr();
        if (parser.peek().type() != Type.EOF) {
            throw new CemBindException("Unexpected trailing token '" + parser.peek().text() + "' in: " + source);
        }
        return expr;
    }

    private static boolean isTruthy(double v) {
        return v != 0.0 && !Double.isNaN(v);
    }

    private static final class Parser {
        private final List<Token> tokens;
        private final CemSymbolResolver resolver;
        private int pos;
        private int depth;

        Parser(List<Token> tokens, CemSymbolResolver resolver) {
            this.tokens = tokens;
            this.resolver = resolver;
        }

        private void enterRecursion() throws CemBindException {
            if (++depth > MAX_RECURSION_DEPTH) {
                throw new CemBindException("Expression nesting exceeds maximum depth of " + MAX_RECURSION_DEPTH);
            }
        }

        private void exitRecursion() {
            depth--;
        }

        Token peek() {
            return tokens.get(Math.min(pos, tokens.size() - 1));
        }

        private Token next() {
            Token t = peek();
            if (pos < tokens.size() - 1) {
                pos++;
            }
            return t;
        }

        private boolean match(Type type) {
            if (peek().type() == type) {
                next();
                return true;
            }
            return false;
        }

        private void expect(Type type) throws CemBindException {
            if (!match(type)) {
                throw new CemBindException("Expected " + type + " but got '" + peek().text() + "'");
            }
        }

        CemExpr parseOr() throws CemBindException {
            enterRecursion();
            try {
                CemExpr left = parseAnd();
                while (match(Type.OR)) {
                    CemExpr a = left;
                    CemExpr b = parseAnd();
                    left = foldBinary(a, b, s -> (isTruthy(a.eval(s)) || isTruthy(b.eval(s))) ? 1.0 : 0.0);
                }
                return left;
            } finally {
                exitRecursion();
            }
        }

        private CemExpr parseAnd() throws CemBindException {
            CemExpr left = parseEquality();
            while (match(Type.AND)) {
                CemExpr a = left;
                CemExpr b = parseEquality();
                left = foldBinary(a, b, s -> (isTruthy(a.eval(s)) && isTruthy(b.eval(s))) ? 1.0 : 0.0);
            }
            return left;
        }

        private CemExpr parseEquality() throws CemBindException {
            CemExpr left = parseComparison();
            while (true) {
                if (match(Type.EQ)) {
                    CemExpr a = left;
                    CemExpr b = parseComparison();
                    left = foldBinary(a, b, s -> Math.abs(a.eval(s) - b.eval(s)) < 1e-6 ? 1.0 : 0.0);
                } else if (match(Type.NE)) {
                    CemExpr a = left;
                    CemExpr b = parseComparison();
                    left = foldBinary(a, b, s -> {
                        double va = a.eval(s);
                        double vb = b.eval(s);
                        return (Double.isNaN(va) || Double.isNaN(vb) || Math.abs(va - vb) >= 1e-6) ? 1.0 : 0.0;
                    });
                } else {
                    break;
                }
            }
            return left;
        }

        private CemExpr parseComparison() throws CemBindException {
            CemExpr left = parseAddSub();
            while (true) {
                if (match(Type.LT)) {
                    CemExpr a = left;
                    CemExpr b = parseAddSub();
                    left = foldBinary(a, b, s -> a.eval(s) < b.eval(s) ? 1.0 : 0.0);
                } else if (match(Type.LE)) {
                    CemExpr a = left;
                    CemExpr b = parseAddSub();
                    left = foldBinary(a, b, s -> a.eval(s) <= b.eval(s) ? 1.0 : 0.0);
                } else if (match(Type.GT)) {
                    CemExpr a = left;
                    CemExpr b = parseAddSub();
                    left = foldBinary(a, b, s -> a.eval(s) > b.eval(s) ? 1.0 : 0.0);
                } else if (match(Type.GE)) {
                    CemExpr a = left;
                    CemExpr b = parseAddSub();
                    left = foldBinary(a, b, s -> a.eval(s) >= b.eval(s) ? 1.0 : 0.0);
                } else {
                    break;
                }
            }
            return left;
        }

        private CemExpr parseAddSub() throws CemBindException {
            CemExpr left = parseMulDiv();
            while (true) {
                if (match(Type.PLUS)) {
                    CemExpr a = left;
                    CemExpr b = parseMulDiv();
                    left = foldBinary(a, b, s -> a.eval(s) + b.eval(s));
                } else if (match(Type.MINUS)) {
                    CemExpr a = left;
                    CemExpr b = parseMulDiv();
                    left = foldBinary(a, b, s -> a.eval(s) - b.eval(s));
                } else {
                    break;
                }
            }
            return left;
        }

        private CemExpr parseMulDiv() throws CemBindException {
            CemExpr left = parseUnary();
            while (true) {
                if (match(Type.STAR)) {
                    CemExpr a = left;
                    CemExpr b = parseUnary();
                    left = foldBinary(a, b, s -> a.eval(s) * b.eval(s));
                } else if (match(Type.SLASH)) {
                    CemExpr a = left;
                    CemExpr b = parseUnary();
                    left = foldBinary(a, b, s -> {
                        double x = a.eval(s);
                        double y = b.eval(s);
                        if (y == 0.0 || !Double.isFinite(x) || !Double.isFinite(y)) {
                            return 0.0;
                        }
                        double res = x / y;
                        return Double.isFinite(res) ? res : 0.0;
                    });
                } else if (match(Type.PERCENT)) {
                    CemExpr a = left;
                    CemExpr b = parseUnary();
                    left = foldBinary(a, b, s -> {
                        double x = a.eval(s);
                        double y = b.eval(s);
                        if (y == 0.0 || !Double.isFinite(x) || !Double.isFinite(y)) {
                            return Double.NaN;
                        }
                        return x % y;
                    });
                } else {
                    break;
                }
            }
            return left;
        }

        private CemExpr parseUnary() throws CemBindException {
            enterRecursion();
            try {
                if (match(Type.MINUS)) {
                    CemExpr inner = parseUnary();
                    return inner.isConstant() ? CemExpr.constant(-inner.eval(null)) : s -> -inner.eval(s);
                }
                if (match(Type.PLUS)) {
                    return parseUnary();
                }
                if (match(Type.NOT)) {
                    CemExpr inner = parseUnary();
                    return inner.isConstant()
                            ? CemExpr.constant(!isTruthy(inner.eval(null)) ? 1.0 : 0.0)
                            : s -> !isTruthy(inner.eval(s)) ? 1.0 : 0.0;
                }
                return parsePrimary();
            } finally {
                exitRecursion();
            }
        }

        private CemExpr parsePrimary() throws CemBindException {
            Token t = peek();
            if (t.type() == Type.NUMBER) {
                next();
                return CemExpr.constant(t.number());
            }
            if (t.type() == Type.LPAREN) {
                next();
                CemExpr inner = parseOr();
                expect(Type.RPAREN);
                return inner;
            }
            if (t.type() == Type.IDENT) {
                next();
                String name = t.text();
                if (match(Type.LPAREN)) {
                    List<CemExpr> args = new ArrayList<>(4);
                    if (peek().type() != Type.RPAREN && peek().type() != Type.EOF) {
                        args.add(parseOr());
                        while (match(Type.COMMA)) {
                            args.add(parseOr());
                        }
                    }
                    expect(Type.RPAREN);
                    return CemFunctionLibrary.build(name.toLowerCase(Locale.ROOT), args);
                }
                return resolveIdentifier(name);
            }
            throw new CemBindException("Unexpected token '" + t.text() + "' in expression");
        }

        private CemExpr resolveIdentifier(String name) throws CemBindException {
            String lower = name.toLowerCase(Locale.ROOT);
            if ("pi".equals(lower)) {
                return CemExpr.constant(Math.PI);
            }
            if ("true".equals(lower)) {
                return CemExpr.constant(1.0);
            }
            if ("false".equals(lower)) {
                return CemExpr.constant(0.0);
            }
            if (lower.startsWith("var.") || lower.startsWith("varb.")) {
                return resolver.resolveLocalVar(lower);
            }
            if (lower.startsWith("render.")) {
                return CemExpr.constant(0.0);
            }
            int dot = name.lastIndexOf('.');
            if (dot > 0 && dot < name.length() - 1) {
                String partPath = name.substring(0, dot);
                String propName = name.substring(dot + 1);
                CemModelVariable var = CemModelVariable.fromName(propName);
                if (var == null) {
                    throw new CemBindException("Unknown model property '" + propName + "' in '" + name + "'");
                }
                return resolver.resolvePartVariable(partPath, var);
            }
            CemRenderParam param = CemRenderParam.fromName(lower);
            if (param == null) {
                throw new CemBindException("Unknown CEM parameter: " + name);
            }
            return resolver.resolveParameter(param);
        }

        private static CemExpr foldBinary(CemExpr a, CemExpr b, CemExpr combined) {
            if (a.isConstant() && b.isConstant()) {
                return CemExpr.constant(combined.eval(null));
            }
            return combined;
        }
    }
}
