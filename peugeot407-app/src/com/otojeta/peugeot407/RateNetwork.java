package com.otojeta.peugeot407;

import android.content.Context;
import android.net.*;

/** Observe only the default Internet route, never bind ANRE requests to the car LAN. */
final class RateNetwork extends ConnectivityManager.NetworkCallback {
    private final Context context;
    private ConnectivityManager manager;
    private boolean active;
    private Network validated;
    RateNetwork(Context c){
        context=c.getApplicationContext();
        try{
            manager=context.getSystemService(ConnectivityManager.class);
            active=true;
            manager.registerDefaultNetworkCallback(this);
        }catch(RuntimeException ex){active=false;}
    }
    @Override public synchronized void onCapabilitiesChanged(Network n,NetworkCapabilities caps){
        if(!active)return;
        if(!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)){
            if(n.equals(validated))validated=null;
        }else if(!n.equals(validated)){
            validated=n;
            DieselSync.networkAvailable(context);
        }
    }
    @Override public synchronized void onLost(Network n){if(n.equals(validated))validated=null;}
    synchronized void close(){
        if(active){
            active=false;
            try{manager.unregisterNetworkCallback(this);}catch(RuntimeException ignored){}
        }
    }
}
