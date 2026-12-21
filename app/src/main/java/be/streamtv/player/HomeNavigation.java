package be.streamtv.player;

import android.graphics.Rect;
import android.view.KeyEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

/** Explicit remote-control routes across nested horizontal shelves. */
final class HomeNavigation {
    static final class Row {
        final View first;final ArrayList<View> members=new ArrayList<>();
        Row(View first){this.first=first;members.add(first);}
        void add(View v){if(v!=null&&!members.contains(v))members.add(v);}
    }
    private static void id(View v){if(v.getId()==View.NO_ID)v.setId(View.generateViewId());}
    private static boolean move(View v){
        if(v==null||!v.isShown()||!v.isEnabled()||!v.requestFocus())return false;
        v.requestRectangleOnScreen(new Rect(0,0,v.getWidth(),v.getHeight()),false);return true;
    }
    static void wire(List<Row> rows){
        for(Row row:rows)for(View v:row.members)id(v);
        for(int i=0;i<rows.size();i++){
            Row current=rows.get(i);final View up=i>0?rows.get(i-1).first:null, down=i+1<rows.size()?rows.get(i+1).first:null;
            for(View v:current.members){
                if(up!=null)v.setNextFocusUpId(up.getId());if(down!=null)v.setNextFocusDownId(down.getId());
                v.setOnKeyListener((view,key,event)->{
                    if(event.getAction()!=KeyEvent.ACTION_DOWN)return false;
                    if(key==KeyEvent.KEYCODE_DPAD_UP)return up==null||move(up);
                    if(key==KeyEvent.KEYCODE_DPAD_DOWN)return down==null||move(down);
                    if(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT){int target=key==KeyEvent.KEYCODE_DPAD_LEFT?view.getNextFocusLeftId():view.getNextFocusRightId();if(target!=View.NO_ID)return move(view.getRootView().findViewById(target));}
                    return false;
                });
            }
        }
    }
    static void appendShelf(List<Row> rows,View more,List<View> tiles){
        rows.add(new Row(more));
        if(!tiles.isEmpty()){Row cards=new Row(tiles.get(0));for(View tile:tiles)cards.add(tile);rows.add(cards);}
        wireShelf(more,tiles);
    }
    static void wireShelf(View more,List<View> tiles){
        id(more);if(tiles.isEmpty())return;
        for(View v:tiles)id(v);
        // Horizontal shortcuts remain available; the header is now its own vertical stop.
        for(int i=0;i<tiles.size();i++){
            View v=tiles.get(i);v.setNextFocusLeftId(i==0?more.getId():tiles.get(i-1).getId());
            v.setNextFocusRightId(i+1<tiles.size()?tiles.get(i+1).getId():more.getId());
        }
        more.setNextFocusLeftId(tiles.get(0).getId());more.setNextFocusRightId(tiles.get(0).getId());
    }
}
