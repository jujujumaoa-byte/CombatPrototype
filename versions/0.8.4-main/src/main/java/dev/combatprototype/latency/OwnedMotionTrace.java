package dev.combatprototype.latency;

/** One exact absolute-velocity source, followed only through explicitly known native operations. */
public final class OwnedMotionTrace {
    public record Vector(double x,double y,double z){
        public Vector add(Vector v){return new Vector(x+v.x,y+v.y,z+v.z);}
        public Vector multiply(Vector v){return new Vector(x*v.x,y*v.y,z*v.z);}
        public boolean finite(){return Double.isFinite(x)&&Double.isFinite(y)&&Double.isFinite(z);}
    }
    private long epoch,id;
    private Vector expected,without;
    public boolean active(){return id>0;}
    public long id(){return id;}
    public void clear(){epoch=id=0;expected=without=null;}
    public void begin(long epoch,long id,Vector before,Vector after){
        clear();if(epoch<=0||id<=0||before==null||after==null||!before.finite()||!after.finite())return;
        this.epoch=epoch;this.id=id;expected=after;without=before;
    }
    private static boolean close(double a,double b){return Double.isFinite(a)&&Double.isFinite(b)&&Math.abs(a-b)<=1e-10*Math.max(1,Math.max(Math.abs(a),Math.abs(b)));}
    public static boolean same(Vector a,Vector b){return a!=null&&b!=null&&close(a.x,b.x)&&close(a.y,b.y)&&close(a.z,b.z);}
    public void affine(Vector before,Vector after,Vector scale,Vector add){
        if(!active())return;
        if(!same(expected,before)||scale==null||add==null||!scale.finite()||!add.finite()||!same(before.multiply(scale).add(add),after)){clear();return;}
        Vector next=without.multiply(scale).add(add);if(!next.finite()){clear();return;}
        expected=after;without=next;
    }
    private static double small(double value){return Math.abs(value)<.003?0:value;}
    private static Vector threshold(Vector value){return new Vector(small(value.x),small(value.y),small(value.z));}
    public void threshold(Vector before,Vector after){
        if(!active())return;
        if(!same(expected,before)||!same(threshold(before),after)){clear();return;}
        expected=after;without=threshold(without);
    }
    /** Unknown setters invalidate, including a foreign write of the exact same numerical value. */
    public void foreignWrite(){clear();}
    public Vector cancel(long epoch,long id,Vector current){
        if(!active()||this.epoch!=epoch||this.id!=id)return null;
        Vector result=same(expected,current)?without:null;clear();return result;
    }
}
