package com.ecbed.remote;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

@SuppressWarnings("deprecation")
public final class MainActivity extends Activity {
    private static final String ADDRESS="C6:0A:86:17:72:E9";
    private static final UUID SERVICE=UUID.fromString("6e403587-b5a3-f393-e0a9-e50e24dcca9e"),
        WRITER=UUID.fromString("6e403588-b5a3-f393-e0a9-e50e24dcca9e");
    private static final int BG=0xff111719, PANEL=0xff202a2d, TEXT=0xfff3f6f5, SUB=0xffa7b9bb,
        TEAL=0xff85d8ce, DARK=0xff133c37, RED=0xffa3313d;
    private final Handler h=new Handler(Looper.getMainLooper());
    private final ArrayList<Button> base=new ArrayList<>(), experimental=new ArrayList<>();
    private BluetoothGatt gatt;
    private BluetoothLeScanner scanner;
    private ScanCallback scanCallback;
    private boolean scanning;
    private BluetoothGattCharacteristic writer;
    private TextView state, note, logView;
    private Button connect, arm, candidates, stop;
    private boolean ready, armed, extra, busy, stopQueued, fault, leaving, destroyed;
    private int seq, pending=-1, active=-1, writeType;
    private int connectGeneration;
    private final Runnable motionTimeout=()->releaseMotion("达到单次 3 秒上限");
    private final Runnable writeTimeout=()->writeFailed("蓝牙写入超时，停止状态未知");
    private final ArrayDeque<String> log=new ArrayDeque<>();

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        seq=getPreferences(MODE_PRIVATE).getInt("nextSequence",1+new Random().nextInt(255));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buildUi(); refresh();
    }
    private int dp(float x){return Math.round(getResources().getDisplayMetrics().density*x);}
    private GradientDrawable bg(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);return t;}
    private Button button(String s,int color,int fg){Button b=new Button(this);b.setText(s);b.setTextColor(fg);b.setTextSize(15);b.setAllCaps(false);b.setPadding(dp(8),dp(6),dp(8),dp(6));b.setMinHeight(0);b.setMinimumHeight(0);b.setElevation(0);b.setBackground(bg(color,16));return b;}
    private void add(LinearLayout parent,View v,int height){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,height<0?height:dp(height));p.setMargins(0,0,0,dp(9));parent.addView(v,p);}
    private LinearLayout row(){LinearLayout r=new LinearLayout(this);r.setOrientation(LinearLayout.HORIZONTAL);return r;}
    private void cell(LinearLayout r,Button b,int height){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(height),1);p.setMargins(dp(3),0,dp(3),0);r.addView(b,p);}
    private void section(LinearLayout root,String label){TextView t=text(label,13,SUB);t.setTypeface(null,Typeface.BOLD);t.setPadding(0,dp(12),0,dp(2));add(root,t,-2);}
    private void buildUi(){
        LinearLayout shell=new LinearLayout(this);shell.setOrientation(1);shell.setBackgroundColor(BG);
        shell.setPadding(dp(18),dp(12),dp(18),dp(10));
        if(Build.VERSION.SDK_INT>=35) shell.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets i=insets.getInsets(WindowInsets.Type.systemBars());v.setPadding(dp(18)+i.left,dp(12)+i.top,dp(18)+i.right,dp(10)+i.bottom);return insets;});
        setContentView(shell);
        TextView title=text("ECBed  /  电动床遥控器",23,TEXT);title.setTypeface(null,Typeface.BOLD);add(shell,title,-2);
        TextView target=text("林氏家居 · 本地蓝牙 · 测试版",13,SUB);add(shell,target,-2);
        LinearLayout connection=row();state=text("未连接",15,TEAL);state.setGravity(Gravity.CENTER_VERTICAL);
        connection.addView(state,new LinearLayout.LayoutParams(0,dp(45),1));connect=button("连接电动床",DARK,TEAL);connect.setOnClickListener(v->{if(scanning){disconnect();return;}if(gatt!=null){if(active!=-1||busy||stopQueued){releaseMotion("请先确认床体停止");showSafety("请确认床体已经停止，再断开连接。若无法停止，请立即使用原厂遥控器或安全断电。");}else if(fault){new AlertDialog.Builder(this).setTitle("停止状态未知").setMessage("请先用原厂遥控器或断电确认床体已经停止，再断开连接。").setNegativeButton("取消",null).setPositiveButton("已确认停止",(d,w)->disconnect()).show();}else disconnect();}else connectBed();});connection.addView(connect,new LinearLayout.LayoutParams(dp(132),dp(45)));add(shell,connection,-2);
        stop=button("■  停止所有运动",RED,Color.WHITE);stop.setTextSize(19);stop.setTypeface(null,Typeface.BOLD);stop.setOnClickListener(v->requestStop("手动停止"));add(shell,stop,58);
        ScrollView sc=new ScrollView(this);sc.setFillViewport(false);shell.addView(sc,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout root=new LinearLayout(this);root.setOrientation(1);sc.addView(root);
        note=text("连接后请在床旁解锁操作。",13,SUB);add(root,note,-2);
        arm=button("解锁床旁操作",DARK,TEAL);arm.setOnClickListener(v->{if(armed){releaseMotion("已锁定");armed=false;extra=false;refresh();}else new AlertDialog.Builder(this).setTitle("确认现场安全").setMessage("床上无人，床底无障碍物，原厂遥控器及断电手段可用。松手会尝试发送 STOP，但蓝牙中断时可能失效。请先验证 STOP，确认后再继续。").setNegativeButton("取消",null).setPositiveButton("已确认",(d,w)->{if(ready&&!busy&&!fault){armed=true;refresh();}}).show();});add(root,arm,48);
        section(root,"姿态调整  /  按住移动，松手停止");
        LinearLayout r=row();cell(r,motion("床头 ↑\n抬升",Protocol.HEAD_UP,false),68);cell(r,motion("床尾 ↑\n抬升 · 待验",Protocol.FOOT_UP,true),68);add(root,r,-2);
        add(root,motion("↑  头尾同时抬升 · 待验",Protocol.BOTH_UP,true),48);
        add(root,motion("FLAT  /  放平 · 待验",Protocol.FLAT,true),56);
        add(root,motion("↓  头尾同时下降 · 待验",Protocol.FLAT,true),48);
        r=row();cell(r,motion("床头 ↓\n下降 · 待验",Protocol.HEAD_DOWN,true),68);cell(r,motion("床尾 ↓\n下降 · 待验",Protocol.FOOT_DOWN,true),68);add(root,r,-2);
        section(root,"舒适模式  /  候选指令，按住测试");
        r=row();cell(r,motion("SNORE\n止鼾",Protocol.SNORE,true),62);cell(r,motion("TV\n看电视",Protocol.TV,true),62);cell(r,motion("Z-G\n零重力",Protocol.ZERO_G,true),62);add(root,r,-2);
        r=row();cell(r,motion("M1\n记忆位置",Protocol.M1,true),62);cell(r,motion("M2\n记忆位置",Protocol.M2,true),62);Button unknown=button("人形键\n功能待确认",PANEL,SUB);unknown.setEnabled(false);unknown.setAlpha(.42f);cell(r,unknown,62);add(root,r,-2);
        candidates=button("启用未验证功能",PANEL,TEAL);candidates.setOnClickListener(v->{if(extra){releaseMotion("关闭候选功能");extra=false;refresh();}else new AlertDialog.Builder(this).setTitle("候选功能尚未实测").setMessage("这些代码来自匹配的 P1 公开协议，实际床型可能不同。每次只测试一个键，松手并观察实际是否停止。放平与同时下降使用同一个候选码。").setNegativeButton("取消",null).setPositiveButton("启用本次测试",(d,w)->{if(ready&&armed&&!busy&&!fault){extra=true;refresh();}}).show();});add(root,candidates,45);
        section(root,"通信记录  /  不代表实际床体位置");logView=text("尚无写入记录",12,SUB);logView.setTypeface(Typeface.MONOSPACE);logView.setPadding(dp(11),dp(10),dp(11),dp(10));logView.setBackground(bg(PANEL,12));add(root,logView,-2);
        TextView footer=text("本地 BLE · 不联网、不自动重连、不后台运行。软件 STOP 不是硬件急停。",12,SUB);add(root,footer,-2);
    }
    private Button motion(String label,int code,boolean candidate){Button b=button(label,PANEL,TEXT);(candidate?experimental:base).add(b);
        b.setOnTouchListener((v,e)->{switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN: v.getParent().requestDisallowInterceptTouchEvent(true); v.setPressed(true); begin(code,label); return true;
            case MotionEvent.ACTION_MOVE: if(e.getX()<0||e.getY()<0||e.getX()>v.getWidth()||e.getY()>v.getHeight()){v.setPressed(false);releaseMotion("手指移出");}return true;
            case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL: case MotionEvent.ACTION_POINTER_DOWN:
                v.setPressed(false);releaseMotion("松手/取消");v.getParent().requestDisallowInterceptTouchEvent(false);return true;
            default:return true;
        }}); b.setOnClickListener(v->Toast.makeText(this,"请按住操作，松手停止",Toast.LENGTH_SHORT).show());return b;
    }
    private String[] permissions(){return Build.VERSION.SDK_INT>=31?new String[]{Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_SCAN}:new String[]{Manifest.permission.ACCESS_FINE_LOCATION};}
    private boolean permission(){for(String p:permissions())if(checkSelfPermission(p)!=PackageManager.PERMISSION_GRANTED)return false;return true;}
    private void connectBed(){
        if(!permission()){requestPermissions(permissions(),7);return;}
        BluetoothManager m=(BluetoothManager)getSystemService(Context.BLUETOOTH_SERVICE);BluetoothAdapter a=m==null?null:m.getAdapter();
        if(a==null||!a.isEnabled()){showSafety("请先在系统设置中打开蓝牙。");return;}
        if(gatt!=null||scanning)return;leaving=false;fault=false;armed=false;extra=false;ready=false;
        final int generation=++connectGeneration;
        try{
            scanner=a.getBluetoothLeScanner();if(scanner==null){showSafety("蓝牙扫描器不可用");return;}
            scanCallback=new ScanCallback(){
                @Override public void onScanResult(int type,ScanResult result){h.post(()->{if(!scanning||generation!=connectGeneration||!ADDRESS.equalsIgnoreCase(result.getDevice().getAddress()))return;stopScan();openGatt(result.getDevice(),generation);});}
                @Override public void onScanFailed(int error){h.post(()->{if(generation==connectGeneration&&scanning){disconnect();showSafety("扫描失败，错误码 "+error);}});}
            };
            scanning=true;refresh();
            ScanFilter filter=new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE)).build();
            scanner.startScan(Collections.singletonList(filter),new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),scanCallback);
            h.postDelayed(()->{if(generation==connectGeneration&&scanning){disconnect();showSafety("未扫描到指定地址的 ECBed。请确认床已通电、手机靠近床体、nRF Connect 已断开；旧版 Android 还需打开定位。若床的地址变化，需要更新工程。");}},10000);
        }catch(RuntimeException ex){disconnect();showSafety("扫描失败："+ex.getMessage());}
    }
    private void stopScan(){scanning=false;BluetoothLeScanner s=scanner;ScanCallback c=scanCallback;scanner=null;scanCallback=null;if(s!=null&&c!=null){try{s.stopScan(c);}catch(RuntimeException ignored){}}}
    private void openGatt(BluetoothDevice d,int generation){
        try{gatt=d.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE);if(gatt==null){connectionFailed("无法创建蓝牙连接");return;}refresh();h.postDelayed(()->{if(generation==connectGeneration&&!ready&&gatt!=null){disconnect();showSafety("连接超时，请关闭 nRF Connect 后重试。");}},12000);}catch(RuntimeException ex){disconnect();showSafety("连接失败："+ex.getMessage());}
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] results){super.onRequestPermissionsResult(r,p,results);if(r==7&&permission())connectBed();}
    private final BluetoothGattCallback callback=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int newState){h.post(()->{if(g!=gatt)return;if(status==BluetoothGatt.GATT_SUCCESS&&newState==BluetoothProfile.STATE_CONNECTED){state.setText("读取服务…");try{if(!g.discoverServices())connectionFailed("无法发现服务");}catch(RuntimeException e){connectionFailed("服务发现失败");}}else if(newState==BluetoothProfile.STATE_DISCONNECTED||status!=BluetoothGatt.GATT_SUCCESS){boolean risk=active!=-1||busy||stopQueued||fault;disconnect();if(risk){fault=true;refresh();showSafety("蓝牙已断开，无法确认床体停止。请使用原厂遥控器或安全断电。");}}});}
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){h.post(()->{if(g!=gatt)return;BluetoothGattService s=g.getService(SERVICE);BluetoothGattCharacteristic c=s==null?null:s.getCharacteristic(WRITER);if(status!=BluetoothGatt.GATT_SUCCESS||c==null){connectionFailed("未找到 ECBed 指令接口");return;}int props=c.getProperties();if((props&BluetoothGattCharacteristic.PROPERTY_WRITE)!=0)writeType=BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;else if((props&BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)!=0)writeType=BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;else{connectionFailed("接口不可写");return;}writer=c;ready=true;append("连接成功：已找到 ECBed 写入接口");refresh();});}
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){h.post(()->{if(g!=gatt||!WRITER.equals(c.getUuid())||!busy)return;h.removeCallbacks(writeTimeout);int sent=pending;busy=false;pending=-1;if(status!=BluetoothGatt.GATT_SUCCESS){writeFailed("写入失败 GATT="+status);return;}append(sent==Protocol.STOP?"STOP 写入完成（须目视确认）":"蓝牙写入完成（非电机确认）");if(stopQueued){stopQueued=false;send(Protocol.STOP);}else if(leaving){disconnect();}refresh();});}
    };
    private void begin(int code,String label){if(!ready||!armed||fault||busy||active!=-1||stopQueued)return;active=code;note.setText("操作中："+label.replace('\n',' ') + "，松手停止");send(code);if(active!=-1&&!fault)h.postDelayed(motionTimeout,3000);refresh();}
    private void releaseMotion(String why){if(active==-1)return;active=-1;h.removeCallbacks(motionTimeout);requestStop(why);}
    private void requestStop(String reason){active=-1;h.removeCallbacks(motionTimeout);append(reason);if(!ready){fault=true;armed=false;extra=false;refresh();showSafety("没有可用的蓝牙连接，不能发送停止指令。请使用原厂遥控器或安全断电。");return;}if(busy){if(pending!=Protocol.STOP)stopQueued=true;}else send(Protocol.STOP);refresh();}
    private void send(int code){
        if(!ready||writer==null||gatt==null||busy){writeFailed("没有可用写入通道");return;}
        int used=seq;seq=Protocol.next(seq);getPreferences(MODE_PRIVATE).edit().putInt("nextSequence",seq).apply();byte[] data=Protocol.frame(used,code);
        busy=true;pending=code;append("TX  "+Protocol.hex(data));
        try{boolean accepted;if(Build.VERSION.SDK_INT>=33){accepted=gatt.writeCharacteristic(writer,data,writeType)==BluetoothStatusCodes.SUCCESS;}else{writer.setWriteType(writeType);writer.setValue(data);accepted=gatt.writeCharacteristic(writer);}if(!accepted){writeFailed("系统未接受蓝牙写入");return;}h.postDelayed(writeTimeout,1500);}catch(RuntimeException ex){writeFailed("蓝牙写入异常");}
    }
    private void writeFailed(String why){
        h.removeCallbacks(writeTimeout);h.removeCallbacks(motionTimeout);busy=false;pending=-1;active=-1;stopQueued=false;fault=true;armed=false;extra=false;leaving=false;append(why);refresh();showSafety(why+"。请立即目视确认床体；若仍在运动，使用原厂遥控器或安全断电。不要依赖 App 的 STOP。");
    }
    private void connectionFailed(String why){disconnect();showSafety(why);}
    private void disconnect(){h.removeCallbacks(writeTimeout);h.removeCallbacks(motionTimeout);++connectGeneration;stopScan();BluetoothGatt old=gatt;gatt=null;writer=null;ready=false;armed=false;extra=false;busy=false;pending=-1;active=-1;stopQueued=false;leaving=false;fault=false;if(old!=null){try{old.disconnect();}catch(RuntimeException ignored){}try{old.close();}catch(RuntimeException ignored){}}refresh();}
    private void append(String s){if(log.size()>=8)log.removeFirst();log.addLast(s);if(logView!=null)logView.setText(android.text.TextUtils.join("\n",log));}
    private void showSafety(String s){if(destroyed||isFinishing())return;new AlertDialog.Builder(this).setTitle("请确认床体安全").setMessage(s).setPositiveButton("知道了",null).show();}
    private void refresh(){if(state==null)return;
        if(fault){state.setText("停止状态未知");state.setTextColor(0xffffa3aa);}else{state.setText(ready?"已连接 · ECBed":scanning?"搜索 ECBed…":gatt!=null?"连接中…":"未连接");state.setTextColor(ready?TEAL:SUB);}
        connect.setText(scanning?"取消扫描":gatt!=null?"断开连接":"连接电动床");connect.setEnabled(!busy&&active==-1);stop.setEnabled(ready);stop.setAlpha(ready?1f:.45f);
        arm.setEnabled(ready&&!busy&&!fault&&active==-1);arm.setText(armed?"锁定操作":"解锁床旁操作");candidates.setEnabled(ready&&armed&&!busy&&!fault&&active==-1);candidates.setText(extra?"关闭未验证功能":"启用未验证功能");
        for(Button b:base) {boolean enabled=ready&&armed&&!fault; b.setEnabled(enabled);b.setAlpha(enabled?1f:.42f);}
        for(Button b:experimental){boolean enabled=ready&&armed&&extra&&!fault;b.setEnabled(enabled);b.setAlpha(enabled?1f:.42f);}
        if(active==-1){note.setText(fault?"停止未确认：先用原厂遥控器或断电。确认安全后可断开并重连。":busy?"正在写入，请等待并目视确认。":armed?"按住移动，松手尝试停止；单次最多 3 秒。":"连接后请在床旁解锁操作。");}
    }
    @Override protected void onPause(){if(scanning)disconnect();releaseMotion("App 离开前台");armed=false;extra=false;refresh();super.onPause();}
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(!focus)releaseMotion("窗口失去焦点");}
    @Override protected void onDestroy(){destroyed=true;releaseMotion("退出 App");if(busy||stopQueued){leaving=true;h.postDelayed(this::disconnect,3500);}else disconnect();super.onDestroy();}
}
