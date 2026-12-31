package com.gooseassist.assist

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ListView

/** Keep the entire history, but only construct views for visible rows. */
internal class LazyOverlayList(context: Context): ListView(context) {
    private val rows=ArrayList<()->View>()
    private val rowAdapter=object: BaseAdapter() {
        override fun getCount()=rows.size
        override fun getItem(position:Int)=rows[position]
        override fun getItemId(position:Int)=position.toLong()
        override fun getView(position:Int,convertView:View?,parent:ViewGroup):View = rows[position]().apply {
            layoutParams=AbsListView.LayoutParams(-1,layoutParams?.height?.takeIf {it>0} ?: -2)
        }
    }
    init {adapter=rowAdapter;divider=null;dividerHeight=0;cacheColorHint=0}
    fun clearRows() {rows.clear()}
    fun addItem(create:()->View) {rows+=create}
    fun publish() {rowAdapter.notifyDataSetChanged()}
}
