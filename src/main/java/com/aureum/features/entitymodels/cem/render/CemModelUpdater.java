package com.aureum.features.entitymodels.cem.render;

import com.aureum.features.entitymodels.cem.expr.CemBindException;
import com.aureum.features.entitymodels.cem.expr.CemEvalState;
import com.aureum.features.entitymodels.cem.expr.CemExpr;
import com.aureum.features.entitymodels.cem.expr.CemExpressionCompiler;
import com.aureum.features.entitymodels.cem.expr.CemModelVariable;
import com.aureum.features.entitymodels.cem.expr.CemParamSource;
import com.aureum.features.entitymodels.cem.expr.CemRenderParam;
import com.aureum.features.entitymodels.cem.expr.CemSmootherStore;
import com.aureum.features.entitymodels.cem.expr.CemSymbolResolver;
import com.aureum.features.entitymodels.cem.model.CemModelDefinition;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import net.minecraft.client.model.ModelRenderer;

import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class CemModelUpdater {
    public static final class SharedState {
        public static final int MAX_TRACKED_ENTITIES = 4096;
        private static final double[] EMPTY = new double[0];
        private int varCount;
        private final Int2ObjectLinkedOpenHashMap<double[]> entityVars = new Int2ObjectLinkedOpenHashMap<>(32);
        private final CemSmootherStore smoothers = new CemSmootherStore();

        void setVarCount(int count) {
            this.varCount = Math.max(0, count);
        }

        double[] getVars(int entityId) {
            if (varCount == 0) {
                return EMPTY;
            }
            double[] arr = entityVars.getAndMoveToLast(entityId);
            if (arr == null) {
                while (entityVars.size() >= MAX_TRACKED_ENTITIES) {
                    entityVars.removeFirst();
                }
                arr = new double[varCount];
                entityVars.put(entityId, arr);
            }
            return arr;
        }

        public int getTrackedEntityVarCount() {
            return entityVars.size();
        }

        public boolean hasEntityVars(int entityId) {
            return entityVars.containsKey(entityId);
        }

        CemSmootherStore getSmoothers() {
            return smoothers;
        }

        public void clear() {
            entityVars.clear();
            smoothers.clear();
        }
    }

    @FunctionalInterface
    private interface CompiledAssignment {
        void apply(CemEvalState state);
    }

    private final CompiledAssignment[] assignments;
    private final SharedState sharedState;
    private final CemEvalState evalState = new CemEvalState();
    private long lastPassToken = 0L;

    private CemModelUpdater(CompiledAssignment[] assignments, SharedState sharedState) {
        this.assignments = assignments;
        this.sharedState = sharedState;
    }

    static CemModelUpdater chain(CemModelUpdater first, CemModelUpdater second) {
        CompiledAssignment[] merged = new CompiledAssignment[first.assignments.length + second.assignments.length];
        System.arraycopy(first.assignments, 0, merged, 0, first.assignments.length);
        System.arraycopy(second.assignments, 0, merged, first.assignments.length, second.assignments.length);
        return new CemModelUpdater(merged, first.sharedState);
    }

    static CemModelUpdater bind(
            CemPartResolver partResolver,
            List<CemModelDefinition.AnimationDef> animDefs,
            Map<String, Integer> localVarSlots,
            SharedState sharedState
    ) throws CemBindException {
        CemSymbolResolver symbolResolver = new CemSymbolResolver() {
            @Override
            public CemExpr resolvePartVariable(String partPath, CemModelVariable variable) throws CemBindException {
                ModelRenderer target = partResolver.resolve(partPath);
                if (target == null) {
                    throw new CemBindException("Model part not found in expression: " + partPath);
                }
                return state -> variable.get(target);
            }

            @Override
            public CemExpr resolveParameter(CemRenderParam param) {
                return state -> state.getParam(param);
            }

            @Override
            public CemExpr resolveLocalVar(String lowerName) {
                int slot = localVarSlots.computeIfAbsent(lowerName, k -> localVarSlots.size());
                return state -> state.getLocalVar(slot);
            }
        };

        CompiledAssignment[] compiled = new CompiledAssignment[animDefs.size()];
        for (int i = 0, n = animDefs.size(); i < n; i++) {
            CemModelDefinition.AnimationDef def = animDefs.get(i);
            compiled[i] = bindAssignment(def.target(), def.expression(), partResolver, symbolResolver, localVarSlots);
        }
        return new CemModelUpdater(compiled, sharedState);
    }

    private static CompiledAssignment bindAssignment(
            String targetText,
            String exprText,
            CemPartResolver partResolver,
            CemSymbolResolver symbolResolver,
            Map<String, Integer> localVarSlots
    ) throws CemBindException {
        String lowerTarget = targetText.toLowerCase(Locale.ROOT);
        if (lowerTarget.startsWith("render.")) {
            CemExpressionCompiler.compile(exprText, symbolResolver);
            return s -> {
            };
        }
        if (lowerTarget.startsWith("var.") || lowerTarget.startsWith("varb.")) {
            int slot = localVarSlots.computeIfAbsent(lowerTarget, k -> localVarSlots.size());
            boolean isBool = lowerTarget.startsWith("varb.");
            CemExpr expr = CemExpressionCompiler.compile(exprText, symbolResolver);
            return isBool
                    ? s -> {
                        double v = expr.eval(s);
                        s.setLocalVar(slot, (v != 0.0 && !Double.isNaN(v)) ? 1.0 : 0.0);
                    }
                    : s -> s.setLocalVar(slot, expr.eval(s));
        }

        int dot = targetText.lastIndexOf('.');
        if (dot <= 0 || dot >= targetText.length() - 1) {
            throw new CemBindException("Invalid animation target: " + targetText);
        }
        String partPath = targetText.substring(0, dot);
        String propName = targetText.substring(dot + 1);
        ModelRenderer target = partResolver.resolve(partPath);
        if (target == null) {
            throw new CemBindException("Model variable target part not found: " + targetText);
        }
        CemModelVariable variable = CemModelVariable.fromName(propName);
        if (variable == null) {
            throw new CemBindException("Unknown model variable property: " + targetText);
        }
        CemExpr expr = CemExpressionCompiler.compile(exprText, symbolResolver);
        return s -> variable.set(target, expr.eval(s));
    }

    public void update() {
        long token = CemRenderContext.getCurrentPassToken();
        if (token != 0L && token == lastPassToken) {
            return;
        }
        lastPassToken = token;
        update(CemRenderContext.getCurrent());
    }

    public void update(CemParamSource paramSource) {
        if (paramSource == null || assignments.length == 0) {
            return;
        }
        int entityId = paramSource.getEntityId();
        evalState.reset(paramSource, entityId, sharedState.getVars(entityId), sharedState.getSmoothers());
        for (int i = 0; i < assignments.length; i++) {
            assignments[i].apply(evalState);
        }
    }
}
