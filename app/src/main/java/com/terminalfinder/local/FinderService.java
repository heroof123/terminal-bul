package com.terminalfinder.local;

import android.app.*;
import android.content.*;

import android.net.*;
import android.net.wifi.WifiManager;
import android.os.*;
import android.util.Log;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.*;
import java.util.concurrent.*;

public class FinderService extends Service {
    static final String PREF="finder", START="start", STOP="stop_alarm", DISABLE="disable";
    static final String LOG_TAG = "TerminalBul";
    private static final String START_REASON = "start_reason";
    static volatile FinderService instance;
    static final Map<String,Peer> peers=new ConcurrentHashMap<>();
    static final Map<String,String> results=new ConcurrentHashMap<>();
    static volatile String status="Kapalı";
    static volatile boolean ringing=false;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService sender=Executors.newSingleThreadScheduledExecutor();
    private final Map<String,Long> seen=new HashMap<>();
    private final Map<String,Pending> pending=new ConcurrentHashMap<>();
    private volatile DatagramSocket socket;
    private volatile Network wifi;
    private volatile boolean running;
    private String id, name, secret;
    private AlarmIdentity alarmIdentity;
    private ProvisionRequest assignment;

    private record ProvisionRequest(String panel, String nonce, InetAddress address, long deadline) {
        boolean matches(Wire.Packet packet, InetAddress source) {
            return panel.equals(packet.from) && nonce.equals(packet.nonce) && address.equals(source)
                    && SystemClock.elapsedRealtime() < deadline;
        }
    }
    private WifiManager.MulticastLock multicast;
    private WifiManager.WifiLock wifiLock;
    private AlarmSound alarmSound;
    private Vibrator vibrator;
    private PowerManager.WakeLock wake;
    private static final int NOTIF=84;

    private final Runnable timeout=()->stopAlarm();
    static final class Peer {final String id,name;final InetAddress addr;final int battery;final long seenAt;Peer(String i,String n,InetAddress a,int b){id=i;name=n;addr=a;battery=b;seenAt=SystemClock.elapsedRealtime();}}
    static final class Pending {final String target;final InetAddress addr;Pending(String t,InetAddress a){target=t;addr=a;}}
    static boolean shouldRun(SharedPreferences prefs) {
        return prefs.getBoolean("enabled", false)
                && !prefs.getString("id", "").isEmpty()
                && !prefs.getString("name", "").isEmpty()
                && prefs.getString("secret", "").length() >= Wire.MIN_GROUP_KEY_LENGTH;
    }

    static void requestStart(Context context, String reason) {
        context.startForegroundService(new Intent(context, FinderService.class)
                .setAction(START).putExtra(START_REASON, reason));
    }

    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        String action=intent==null?START:intent.getAction();
        if(DISABLE.equals(action)){getSharedPreferences(PREF,0).edit().putBoolean("enabled",false).apply();stopSelf();return START_NOT_STICKY;}
        if(STOP.equals(action)){stopAlarm();return running?START_STICKY:START_NOT_STICKY;}
        if(running)return START_STICKY;
        SharedPreferences prefs = getSharedPreferences(PREF, MODE_PRIVATE);
        if (!shouldRun(prefs)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        id = prefs.getString("id", "");
        name = prefs.getString("name", "");
        secret = prefs.getString("secret", "");
        alarmIdentity = new AlarmIdentity(this);
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("finder","Terminal Bul servisi",NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIF, notification(false));
        running = true;
        status = "Wi-Fi bekleniyor";
        instance = this;
        String reason = intent == null ? "system restart" : intent.getStringExtra(START_REASON);
        Log.i(LOG_TAG, "Finder service started: " + (reason == null ? "start request" : reason));
        WifiManager wm=(WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
        try{multicast=wm.createMulticastLock("terminalfinder-discovery");multicast.setReferenceCounted(false);multicast.acquire();wifiLock=wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,"terminalfinder-wifi");wifiLock.setReferenceCounted(false);wifiLock.acquire();}catch(Exception ignored){}
        worker.execute(this::networkLoop);
        sender.scheduleWithFixedDelay(()->{try{announce();}catch(Exception ignored){}},2,12,TimeUnit.SECONDS);
        return START_STICKY;
    }
    private Notification notification(boolean alarm){
        int f=PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),f);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,FinderService.class).setAction(STOP),f);
        Notification.Builder b=new Notification.Builder(this,"finder").setSmallIcon(android.R.drawable.ic_menu_search).setContentTitle(alarm?"Terminal aranıyor!":"Terminal Bul aktif").setContentText(alarm?"Alarmı durdurmak için dokunun.":"Yerel Wi-Fi üzerinden aramaya hazır").setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true);
        if(alarm)b.addAction(new Notification.Action.Builder(null,"Alarmı sustur",stop).build());return b.build();
    }
    private Network findWifi(){ConnectivityManager cm=getSystemService(ConnectivityManager.class);for(Network n:cm.getAllNetworks()){NetworkCapabilities c=cm.getNetworkCapabilities(n);if(c!=null&&c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))return n;}return null;}
    private LinkProperties links(Network n){return n==null?null:getSystemService(ConnectivityManager.class).getLinkProperties(n);}
    private Inet4Address localAddress(Network n){LinkProperties lp=links(n);if(lp!=null)for(LinkAddress l:lp.getLinkAddresses())if(l.getAddress() instanceof Inet4Address)return (Inet4Address)l.getAddress();return null;}
    private void networkLoop(){
        while(running){
            Network n=findWifi();Inet4Address local=localAddress(n);
            if(n==null||local==null){status="Wi-Fi bekleniyor";sleep();continue;}
            try(DatagramSocket s=new DatagramSocket(null)){
                s.setReuseAddress(true);s.setBroadcast(true);s.bind(new InetSocketAddress(Wire.PORT));n.bindSocket(s);s.setSoTimeout(2000);wifi=n;socket=s;status="Hazır • "+local.getHostAddress();
                announce();
                while(running&&n.equals(findWifi())&&local.equals(localAddress(n))){
                    DatagramPacket d=new DatagramPacket(new byte[Wire.MAX_PACKET+1],Wire.MAX_PACKET+1);
                    try{s.receive(d);if(d.getLength()<=Wire.MAX_PACKET&&d.getAddress() instanceof Inet4Address&&sameSubnet(d.getAddress()))receive(d);}catch(SocketTimeoutException ignored){}catch(Exception ignored){}
                }
            }catch(Exception e){status="Ağ hatası: "+e.getClass().getSimpleName();sleep();}finally{socket=null;wifi=null;}
        }
    }
    private void sleep(){try{Thread.sleep(1500);}catch(InterruptedException ignored){}}
    private int battery(){BatteryManager b=getSystemService(BatteryManager.class);int v=b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);return v>=0&&v<=100?v:-1;}
    private String info(){return battery()+":"+name;}
    private boolean sameSubnet(InetAddress addr){LinkProperties lp=links(wifi);if(lp==null||!(addr instanceof Inet4Address))return false;byte[] a=addr.getAddress();for(LinkAddress l:lp.getLinkAddresses()){if(!(l.getAddress() instanceof Inet4Address))continue;byte[] b=l.getAddress().getAddress();int bits=l.getPrefixLength();boolean ok=true;for(int i=0;i<4;i++){int k=Math.max(0,Math.min(8,bits-i*8));int mask=k==0?0:(0xff<<(8-k))&255;if(((a[i]^b[i])&mask)!=0)ok=false;}if(ok)return true;}return false;}
    private void send(String type, String to, String nonce, String data, InetAddress address) throws Exception {
        send(type, to, nonce, data, address, Wire.PORT);
    }

    private void send(String type, String to, String nonce, String data, InetAddress address, int port)
            throws Exception {
        sendEncoded(Wire.encode(type, id, to, nonce, data, secret), address, port);
    }

    private void sendEncoded(String encoded, InetAddress address, int port) throws SocketException, java.io.IOException {
        DatagramSocket current = socket;
        if (current == null || current.isClosed()) throw new SocketException();
        byte[] bytes = encoded.getBytes(StandardCharsets.UTF_8);
        current.send(new DatagramPacket(bytes, bytes.length, address, port));
    }
    private void announce()throws Exception{
        LinkProperties lp=links(wifi);if(lp==null)return;
        for(LinkAddress l:lp.getLinkAddresses())if(l.getAddress() instanceof Inet4Address&&l.getPrefixLength()<31){byte[] b=l.getAddress().getAddress();int bits=l.getPrefixLength();for(int i=0;i<4;i++){int k=Math.max(0,Math.min(8,bits-i*8));int mask=k==0?0:(0xff<<(8-k))&255;b[i]=(byte)((b[i]&mask)|(~mask&255));}send("HELLO","*",Wire.nonce(),info(),InetAddress.getByAddress(b));}
    }
    void discover(){sender.execute(()->{try{announce();}catch(Exception ignored){}});}
    void manual(String ip){sender.execute(()->{try{if(!ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))throw new IllegalArgumentException();InetAddress a=InetAddress.getByName(ip);if(!sameSubnet(a)||a.isAnyLocalAddress()||a.isLoopbackAddress()||a.isMulticastAddress())throw new IllegalArgumentException();send("HELLO","*",Wire.nonce(),info(),a);status="IP sorgusu gönderildi: "+ip;}catch(Exception e){status="IP sorgusu başarısız: aynı Wi-Fi alt ağı gerekli";}});}
    boolean canSendAlarm() {
        return alarmIdentity.hasDelegation(id, localAddress(wifi), System.currentTimeMillis());
    }

    private void receive(DatagramPacket d)throws Exception{
        long stamp = System.currentTimeMillis();
        Wire.Packet p = Wire.decode(new String(d.getData(), 0, d.getLength(), StandardCharsets.UTF_8), secret, stamp);
        if(p.from.equals(id)||(!p.to.equals(id)&&!p.to.equals("*")))return;
        if((p.type.equals("SRING")||p.type.equals("ACK")||p.type.equals("HERE"))&&!p.to.equals(id))return;
        if (p.type.equals("SRING")) {
            receiveAlarm(p, d.getAddress(), d.getPort(), stamp);
            return;
        }
        long now=SystemClock.elapsedRealtime();seen.entrySet().removeIf(e->now-e.getValue()>125000);
        String replay=p.from+":"+p.type+":"+p.nonce;
        boolean dup=seen.containsKey(replay);if(!dup){if(seen.size()>=4096)return;seen.put(replay,now);}
        if(dup)return;
        switch (p.type) {
            case "OFFER":
                if (p.to.equals(id)) send("PAIR", p.from, p.nonce, alarmIdentity.offerPanel(p.payload),
                        d.getAddress(), d.getPort());
                return;
            case "GRANTQ":
                if (p.to.equals(id)) prepareAssignment(p, d);
                return;
            case "GRANT":
                if (p.to.equals(id)) storeAssignment(p, d);
                return;
            case "PAIR":
            case "GRANTR":
            case "GRANTOK":
                return;
        }
        if(p.type.equals("ACK")){Pending req=pending.get(p.nonce);if(req!=null&&req.target.equals(p.from)&&req.addr.equals(d.getAddress())&&pending.remove(p.nonce,req))results.put(p.from,p.data.equals("OK")?"Alarm başlatıldı (cihaz onayı)":"Cihaz alarmı başlatamadı");return;}
        if (p.type.equals("HELLO") && p.data.equals(Wire.PANEL_QUERY)) {
            send("HERE", p.from, p.nonce, info(), d.getAddress(), d.getPort());
            return;
        }
        int colon=p.data.indexOf(':');if(colon<1)return;int bat=Integer.parseInt(p.data.substring(0,colon));String nick=p.data.substring(colon+1);if(nick.isEmpty()||nick.length()>40||bat < -1||bat>100)return;
        if(peers.size()<500||peers.containsKey(p.from))peers.put(p.from,new Peer(p.from,nick,d.getAddress(),bat));
        if(p.type.equals("HELLO"))send("HERE",p.from,Wire.nonce(),info(),d.getAddress());
    }
    private void prepareAssignment(Wire.Packet packet, DatagramPacket datagram) throws Exception {
        if (!alarmIdentity.verifyPanelProvision(packet, 0)) return;
        KeyStore store = alarmIdentity.operatorStore();
        ProvisionRequest request = new ProvisionRequest(packet.from, packet.nonce, datagram.getAddress(),
                SystemClock.elapsedRealtime() + 20_000L);
        sendProvision("GRANTR", packet, AlarmIdentity.operatorModulus(store), store, datagram);
        assignment = request;
    }

    private void storeAssignment(Wire.Packet packet, DatagramPacket datagram) throws Exception {
        if (assignment == null || !assignment.matches(packet, datagram.getAddress())) return;
        Inet4Address local = localAddress(wifi);
        if (local == null) return;
        alarmIdentity.acceptCredential(packet, local);
        sendProvision("GRANTOK", packet, new byte[0], alarmIdentity.operatorStore(), datagram);
        assignment = null;
    }

    private void sendProvision(String type, Wire.Packet request, byte[] body, KeyStore store,
                               DatagramPacket replyTo) throws Exception {
        long stamp = System.currentTimeMillis();
        byte[] payload = alarmIdentity.signProvision(store, type, id, request.from, stamp, request.nonce, body);
        sendEncoded(Wire.encode(type, id, request.from, stamp, request.nonce, payload, secret),
                replyTo.getAddress(), replyTo.getPort());
    }

    private void receiveAlarm(Wire.Packet packet, InetAddress source, int port, long stamp) {
        if (!running || !alarmIdentity.authorize(packet, source, stamp)) return;
        main.post(() -> {
            if (!running) return;
            boolean started = startAlarm();
            Log.i(LOG_TAG, "Authorized alarm " + (started ? "started" : "failed") + " (" + packet.nonce + ")");
            sender.execute(() -> {
                try {
                    send("ACK", packet.from, packet.nonce, started ? "OK" : "ERROR", source, port);
                } catch (Exception ignored) {
                }
            });
        });
    }

    void ring(Peer peer) {
        sender.execute(() -> {
            if (!sameSubnet(peer.addr)) {
                results.put(peer.id, "Cihaz aynı Wi-Fi alt ağında değil");
                return;
            }
            String nonce = Wire.nonce();
            long stamp = System.currentTimeMillis();
            byte[] signature;
            try {
                signature = alarmIdentity.signDelegated(id, peer.id, localAddress(wifi), stamp, nonce);
            } catch (Exception denied) {
                results.put(peer.id, "Bu IP adresinde geçerli alarm yetkisi yok");
                return;
            }
            Pending request = new Pending(peer.id, peer.addr);
            pending.put(nonce, request);
            results.put(peer.id, "Komut gönderiliyor…");
            try {
                sendEncoded(Wire.encode("SRING", id, peer.id, stamp, nonce, signature, secret), peer.addr, Wire.PORT);
                sender.schedule(() -> {
                    if (pending.remove(nonce, request)) results.put(peer.id, "Onay alınamadı; tekrar deneyin");
                }, 5, TimeUnit.SECONDS);
            } catch (Exception error) {
                pending.remove(nonce, request);
                results.put(peer.id, "Gönderilemedi");
            }
        });
    }
    private long lastAlarmStart=-120000;
    private boolean startAlarm(){
        if(ringing)return true;long now=SystemClock.elapsedRealtime();if(now-lastAlarmStart<15000)return false;
        stopAlarm();try{alarmSound=new AlarmSound();ringing=true;lastAlarmStart=now;
            vibrator=getSystemService(Vibrator.class);if(vibrator!=null&&vibrator.hasVibrator())try{vibrator.vibrate(VibrationEffect.createWaveform(new long[]{0,450,450},0));}catch(Exception ignored){}
            try{wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TerminalFinder:Alarm");wake.acquire(65000);}catch(Exception ignored){}
            main.postDelayed(timeout,60000);getSystemService(NotificationManager.class).notify(NOTIF,notification(true));return true;
        }catch(Exception e){stopAlarm();return false;}
    }
    private void stopAlarm(){ringing=false;main.removeCallbacks(timeout);if(alarmSound!=null){try{alarmSound.close();}catch(RuntimeException ignored){}alarmSound=null;}if(vibrator!=null)try{vibrator.cancel();}catch(Exception ignored){}if(wake!=null&&wake.isHeld())wake.release();wake=null;if(running)getSystemService(NotificationManager.class).notify(NOTIF,notification(false));}
    @Override public void onDestroy(){running=false;instance=null;status="Kapalı";stopAlarm();DatagramSocket s=socket;if(s!=null)s.close();worker.shutdownNow();sender.shutdownNow();if(multicast!=null&&multicast.isHeld())multicast.release();if(wifiLock!=null&&wifiLock.isHeld())wifiLock.release();peers.clear();results.clear();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
}
