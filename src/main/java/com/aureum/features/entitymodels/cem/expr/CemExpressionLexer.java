package com.aureum.features.entitymodels.cem.expr;

import java.util.ArrayList;
import java.util.List;

final class CemExpressionLexer {
    enum Type {
        NUMBER, IDENT, PLUS, MINUS, STAR, SLASH, PERCENT,
        LPAREN, RPAREN, COMMA,
        LT, LE, GT, GE, EQ, NE, AND, OR, NOT, EOF
    }

    record Token(Type type, String text, double number) {
    }

    private CemExpressionLexer() {
    }

    static List<Token> tokenize(String source) throws CemBindException {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        int n = source.length();
        while (i < n) {
            char c = source.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if ((c >= '0' && c <= '9') || (c == '.' && i + 1 < n && Character.isDigit(source.charAt(i + 1)))) {
                int start = i;
                while (i < n && (Character.isDigit(source.charAt(i)) || source.charAt(i) == '.')) {
                    i++;
                }
                if (i < n && (source.charAt(i) == 'e' || source.charAt(i) == 'E')) {
                    i++;
                    if (i < n && (source.charAt(i) == '+' || source.charAt(i) == '-')) {
                        i++;
                    }
                    while (i < n && Character.isDigit(source.charAt(i))) {
                        i++;
                    }
                }
                String numStr = source.substring(start, i);
                try {
                    tokens.add(new Token(Type.NUMBER, numStr, Double.parseDouble(numStr)));
                } catch (NumberFormatException e) {
                    throw new CemBindException("Invalid number literal: " + numStr);
                }
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < n) {
                    char ch = source.charAt(i);
                    if (Character.isLetterOrDigit(ch) || ch == '_' || ch == '.' || ch == ':') {
                        i++;
                    } else {
                        break;
                    }
                }
                tokens.add(new Token(Type.IDENT, source.substring(start, i), 0.0));
                continue;
            }
            switch (c) {
                case '+' -> { tokens.add(new Token(Type.PLUS, "+", 0)); i++; }
                case '-' -> { tokens.add(new Token(Type.MINUS, "-", 0)); i++; }
                case '*' -> { tokens.add(new Token(Type.STAR, "*", 0)); i++; }
                case '/' -> { tokens.add(new Token(Type.SLASH, "/", 0)); i++; }
                case '%' -> { tokens.add(new Token(Type.PERCENT, "%", 0)); i++; }
                case '(' -> { tokens.add(new Token(Type.LPAREN, "(", 0)); i++; }
                case ')' -> { tokens.add(new Token(Type.RPAREN, ")", 0)); i++; }
                case ',' -> { tokens.add(new Token(Type.COMMA, ",", 0)); i++; }
                case '<' -> {
                    if (i + 1 < n && source.charAt(i + 1) == '=') {
                        tokens.add(new Token(Type.LE, "<=", 0));
                        i += 2;
                    } else {
                        tokens.add(new Token(Type.LT, "<", 0));
                        i++;
                    }
                }
                case '>' -> {
                    if (i + 1 < n && source.charAt(i + 1) == '=') {
                        tokens.add(new Token(Type.GE, ">=", 0));
                        i += 2;
                    } else {
                        tokens.add(new Token(Type.GT, ">", 0));
                        i++;
                    }
                }
                case '=' -> {
                    if (i + 1 < n && source.charAt(i + 1) == '=') {
                        tokens.add(new Token(Type.EQ, "==", 0));
                        i += 2;
                    } else {
                        throw new CemBindException("Unexpected '=' in expression");
                    }
                }
                case '!' -> {
                    if (i + 1 < n && source.charAt(i + 1) == '=') {
                        tokens.add(new Token(Type.NE, "!=", 0));
                        i += 2;
                    } else {
                        tokens.add(new Token(Type.NOT, "!", 0));
                        i++;
                    }
                }
                case '&' -> {
                    if (i + 1 < n && source.charAt(i + 1) == '&') {
                        tokens.add(new Token(Type.AND, "&&", 0));
                        i += 2;
                    } else {
                        throw new CemBindException("Unexpected '&' in expression");
                    }
                }
                case '|' -> {
                    if (i + 1 < n && source.charAt(i + 1) == '|') {
                        tokens.add(new Token(Type.OR, "||", 0));
                        i += 2;
                    } else {
                        throw new CemBindException("Unexpected '|' in expression");
                    }
                }
                default -> throw new CemBindException("Unexpected character '" + c + "' in expression");
            }
        }
        tokens.add(new Token(Type.EOF, "", 0));
        return tokens;
    }
}
