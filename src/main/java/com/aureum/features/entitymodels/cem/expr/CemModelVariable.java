package com.aureum.features.entitymodels.cem.expr;

import net.minecraft.client.model.ModelRenderer;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public enum CemModelVariable {
    TX("tx") {
        @Override
        public double get(ModelRenderer mr) {
            return mr.rotationPointX;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            mr.rotationPointX = (float) value;
        }
    },
    TY("ty") {
        @Override
        public double get(ModelRenderer mr) {
            return mr.rotationPointY;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            mr.rotationPointY = (float) value;
        }
    },
    TZ("tz") {
        @Override
        public double get(ModelRenderer mr) {
            return mr.rotationPointZ;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            mr.rotationPointZ = (float) value;
        }
    },
    RX("rx") {
        @Override
        public double get(ModelRenderer mr) {
            return mr.rotateAngleX;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            mr.rotateAngleX = (float) value;
        }
    },
    RY("ry") {
        @Override
        public double get(ModelRenderer mr) {
            return mr.rotateAngleY;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            mr.rotateAngleY = (float) value;
        }
    },
    RZ("rz") {
        @Override
        public double get(ModelRenderer mr) {
            return mr.rotateAngleZ;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            mr.rotateAngleZ = (float) value;
        }
    },
    OX("ox") {
        @Override
        public double get(ModelRenderer mr) {
            return mr.offsetX;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            mr.offsetX = (float) value;
        }
    },
    OY("oy") {
        @Override
        public double get(ModelRenderer mr) {
            return mr.offsetY;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            mr.offsetY = (float) value;
        }
    },
    OZ("oz") {
        @Override
        public double get(ModelRenderer mr) {
            return mr.offsetZ;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            mr.offsetZ = (float) value;
        }
    },
    SX("sx") {
        @Override
        public double get(ModelRenderer mr) {
            return (mr instanceof CemScalablePart sp) ? sp.getScaleX() : 1.0;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            if (mr instanceof CemScalablePart sp) {
                sp.setScaleX((float) value);
            }
        }
    },
    SY("sy") {
        @Override
        public double get(ModelRenderer mr) {
            return (mr instanceof CemScalablePart sp) ? sp.getScaleY() : 1.0;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            if (mr instanceof CemScalablePart sp) {
                sp.setScaleY((float) value);
            }
        }
    },
    SZ("sz") {
        @Override
        public double get(ModelRenderer mr) {
            return (mr instanceof CemScalablePart sp) ? sp.getScaleZ() : 1.0;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            if (mr instanceof CemScalablePart sp) {
                sp.setScaleZ((float) value);
            }
        }
    },
    VISIBLE("visible") {
        @Override
        public double get(ModelRenderer mr) {
            return mr.showModel ? 1.0 : 0.0;
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            mr.showModel = !Double.isNaN(value) && value != 0.0;
        }
    },
    VISIBLE_BOXES("visible_boxes") {
        @Override
        public double get(ModelRenderer mr) {
            return (mr instanceof CemScalablePart sp) ? (sp.isShowBoxes() ? 1.0 : 0.0) : (mr.showModel ? 1.0 : 0.0);
        }

        @Override
        public void set(ModelRenderer mr, double value) {
            if (mr instanceof CemScalablePart sp) {
                sp.setShowBoxes(!Double.isNaN(value) && value != 0.0);
            }
        }
    };

    private static final Map<String, CemModelVariable> BY_NAME = buildLookup();

    private final String key;

    CemModelVariable(String key) {
        this.key = key;
    }

    public abstract double get(ModelRenderer mr);

    public abstract void set(ModelRenderer mr, double value);

    public static CemModelVariable fromName(String name) {
        if (name == null) {
            return null;
        }
        return BY_NAME.get(name.toLowerCase(Locale.ROOT));
    }

    private static Map<String, CemModelVariable> buildLookup() {
        CemModelVariable[] values = values();
        Map<String, CemModelVariable> map = new HashMap<>(values.length * 2);
        for (CemModelVariable var : values) {
            map.put(var.key, var);
        }
        return map;
    }
}
