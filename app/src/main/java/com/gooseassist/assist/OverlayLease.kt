package com.gooseassist.assist

/** Main-thread ownership: an entry created in the foreground is handed to the service,
 * rather than replaced after the permission selector has switched to the game. */
internal class OverlayLease<T> {
    var current:T?=null;private set
    var owner:Any?=null;private set
    private var pending=false
    private var generation=0L
    fun prepare(create:()->T):Long? {
        if(pending || owner!=null)return null
        if(current==null)current=create()
        pending=true
        return ++generation
    }
    fun isPending(token:Long)=pending && generation==token && owner==null
    fun acquire(newOwner:Any,create:()->T):T {
        if(current==null)current=create()
        owner=newOwner;pending=false;generation++
        return current!!
    }
    fun cancelPending(destroy:(T)->Unit) {
        if(owner!=null)return
        generation++;pending=false;current?.let(destroy);current=null
    }
    fun release(oldOwner:Any,destroy:(T)->Unit):Boolean {
        if(owner!==oldOwner)return false
        owner=null;generation++;pending=false;current?.let(destroy);current=null
        return true
    }
}
