"""SM-A075F smoke test on Android ART using a locally built debug APK.

From Appsource on Windows, build :app:assemblePrimaryDebug, then run this script
with one authorized SM-A075F connected via ADB. Requires JDK 17, Android SDK 36
and build-tools 36.0.0. Synthetic observations only. No package installation.
"""
import tempfile, pathlib, os, subprocess as sp, uuid
def run(*a):
    sp.run([str(x) for x in a], check=True, timeout=100)
sdk=pathlib.Path(os.environ["ANDROID_HOME"])
platform=sdk/"platforms/android-36/android.jar"
d8=sdk/"build-tools/36.0.0/d8.bat"
app=pathlib.Path("app/build/outputs/apk/primary/debug/app-primary-debug.apk")
classes=pathlib.Path("app/build/tmp/kotlin-classes/primaryDebug")
if not (app.exists() and classes.exists() and platform.exists() and d8.exists()):
    raise SystemExit('Build primaryDebug and check SDK 36 paths first')
if sp.check_output(['adb','shell','getprop','ro.product.model'], timeout=10).strip()!=b'SM-A075F':
    raise SystemExit('Expected SM-A075F')
source=r'''
import horizon.observatory.resilience.*;
import horizon.observatory.domain.model.*;
import horizon.observatory.ui.DecisionLogFormatter;
public class HorizonDrSmoke {
    static long s = 1000000000L;
    static String fix = "{\"latitude\":0,\"longitude\":0,\"accuracyMeters\":5,\"speedMetersPerSecond\":2,\"bearingDegrees\":90,\"provider\":\"gps\",\"isMock\":false}";
    static RawObservation obs(ObservationType kind, String data, long t, long now) {
        return new RawObservation(kind,10000L,"gps",data,t,now,1L,"TEST", CapabilityState.AVAILABLE_NOW,
            EvidenceStatus.MEASURED,ObservationProvenance.RAW_ACQUISITION,TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS,null);
    }
    static void check(boolean ok,String msg) { if(!ok) throw new AssertionError(msg); }
    public static void main(String[] args) {
        ResilienceRuntime rt=new ResilienceRuntime();
        rt.accept(obs(ObservationType.GNSS_STATUS,"{}",s,s));
        check(rt.getNavigationState()!=NavigationState.FULL_GNSS,"pre-anchor");
        rt.accept(obs(ObservationType.GNSS_FIX,fix.replace("false","true"),s,s));
        rt.accept(obs(ObservationType.GNSS_FIX,fix,s,6*s+1));
        check(rt.getDebugLastValidPvtNs()==null,"mock and stale");
        rt.accept(obs(ObservationType.GNSS_FIX,fix,7*s,7*s));
        NavigationEstimate e=null;
        int n=0;
        for(long i=8;i<=30;i++) {
            ResilienceRuntimeUpdate u=rt.accept(obs(ObservationType.SENSOR_ACCEL,"{}",i*s,i*s));
            if(u!=null && u.getEstimate()!=null) {
                e=u.getEstimate(); n++;
                check(e.getAnchorTimestampMonotonicNs()==7*s && i<=27,"anchor bound");
                check(Math.abs(Math.toRadians(e.getLongitudeDeg())*6371008.8-2*(i-7))<1e-5,"range");
            }
        }
        check(n>0 && rt.getNavigationState()==NavigationState.GNSS_LOST,"loss");
        ResilientLocationSnapshot x=new ResilientLocationSnapshot(e.getLatitudeDeg(),e.getLongitudeDeg(),null,e.getHorizontalUncertaintyM(),
            null,e.getTimestampMonotonicNs(),e.getNavigationState(),e.getProvenance(),ResilientFixKind.SHORT_HORIZON_ESTIMATE,
            null,e.getSpeedMps(),e.getBearingDeg(),e.getEstimator(),e.getAnchorTimestampMonotonicNs());
        SnapshotDecodeResult d=ResilientLocationCodec.INSTANCE.decode(ResilientLocationCodec.INSTANCE.encode(x));
        check(ResilientLocationContract.INSTANCE.row(d,27*s,new SnapshotFreshnessPolicy()).get("latitudeDeg")!=null,"20s valid");
        check(ResilientLocationContract.INSTANCE.row(d,27*s+1,new SnapshotFreshnessPolicy()).get("latitudeDeg")==null,"expiry");
        String raw="{\"event\":\"RESILIENCE_UPDATE\",\"details\":{\"estimate\":{\"fixKind\":\"SHORT_HORIZON_ESTIMATE\",\"anchorAgeMs\":8000,\"latitudeDeg\":38.12}}}";
        String out=DecisionLogFormatter.INSTANCE.format("SYSTEM_EVENT",raw).getSummary();
        check(out.contains("8000 ms") && !out.contains("38.12"),"summary");
        for(long i=31;i<=36;i++) rt.accept(obs(ObservationType.GNSS_FIX,fix,i*s,i*s));
        check(rt.getNavigationState()==NavigationState.FULL_GNSS,"recovery");
        ResilienceRuntime delayed = new ResilienceRuntime();
        for(long i=1;i<=3;i++) delayed.accept(obs(ObservationType.GNSS_FIX,fix,i*s,i*s));
        for(long i=1;i<=6;i++) delayed.accept(obs(ObservationType.SENSOR_ACCEL,"{}",8*s+i,8*s+i));
        check(delayed.getNavigationState()==NavigationState.COASTING_ESTIMATE,"expected coasting");
        delayed.accept(obs(ObservationType.GNSS_FIX,fix,8*s,12*s));
        for(long i=1;i<=6;i++) {
            delayed.accept(obs(ObservationType.SENSOR_ACCEL,"{}",12*s+i,12*s+i));
            check(delayed.getNavigationState()!=NavigationState.FULL_GNSS &&
                  delayed.getNavigationState()!=NavigationState.RECOVERY,"single late fix reused old streak");
        }
        System.out.println("ART delayed-fix regression PASS");
        System.out.println("ART smoke PASS: Android JSON, startup, mock, stale, "+n+" projections, expiry +1ns, redaction, recovery");
    }
}
'''
with tempfile.TemporaryDirectory(prefix="horizon-dr-smoke-") as tmp:
    p=pathlib.Path(tmp)
    java=p/'HorizonDrSmoke.java'
    java.write_text(source, encoding="utf-8")
    run('javac','--release','11','-classpath',str(classes),java)
    run(d8,'--lib',platform,'--min-api','26','--output',p,p/'HorizonDrSmoke.class')
    target='/data/local/tmp/horizon-dr-'+uuid.uuid4().hex[:12]
    run('adb','shell','mkdir',target)
    try:
        run('adb','push',p/'classes.dex',target+'/test.dex')
        run('adb','push',app,target+'/app.apk')
        run('adb','shell','chmod','444',target+'/app.apk',target+'/test.dex')
        run('adb','shell','CLASSPATH='+target+'/test.dex:'+target+'/app.apk','app_process','/system/bin','HorizonDrSmoke')
    finally:
        run('adb','shell','rm','-f',target+'/test.dex',target+'/app.apk')
        run('adb','shell','rmdir',target)
        print('device staging cleaned')
