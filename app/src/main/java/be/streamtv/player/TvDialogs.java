package be.streamtv.player;

import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.*;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.ExoPlayer;
import java.util.*;

/** Recycled, DPAD-friendly lists for catalogs with hundreds of groups or tracks. */
@androidx.media3.common.util.UnstableApi
final class TvDialogs {
    private final MainActivity h;
    TvDialogs(MainActivity h) { this.h = h; }
    private static String key(String s) { return s.toLowerCase(Locale.ROOT).trim(); }
    private static boolean contains(String s, String query) { return key(s).contains(key(query)); }
    private final class Entry {
        final String id, title, sub, keywords;
        final boolean selected;
        Entry(String id, String title, String sub, String keywords, boolean selected) {
            this.id=id; this.title=title; this.sub=sub; this.keywords=keywords; this.selected=selected;
        }
        boolean matches(String q) { return contains(title+" "+sub+" "+keywords,q); }
    }
    private interface Pick { void choose(Entry e); }
    private final class Picker {
        final Dialog dialog;
        final boolean compact;
        Button previous, next;
        final LinearLayout outer, top, actions;
        final EditText search;
        final TextView count;
        final ListView list;
        final ArrayList<Entry> entries=new ArrayList<>(), shown=new ArrayList<>();
        final BaseAdapter adapter;
        Pick pick;
        Runnable afterClose;
        String selectedId;
        Picker(String title, String hint, boolean compact) {
            this.compact=compact;
            outer=h.column();
            outer.setBackground(h.rounded(0xff151e2b,0xff344256,1,18));
            outer.setPadding(h.dp(16),h.dp(13),h.dp(16),h.dp(12));
            TextView heading=h.label(title,h.wide()?21:19);
            heading.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
            heading.setPadding(0,0,0,h.dp(8));
            outer.addView(heading,new LinearLayout.LayoutParams(-1,-2));

            // Fixed list viewport, no nested ScrollView and no view per provider group.
            top=h.column(); outer.addView(top,new LinearLayout.LayoutParams(-1,-2));
            search=new EditText(h); search.setSingleLine(true); search.setTextSize(15);
            search.setHint(hint); search.setTextColor(MainActivity.FG); search.setHintTextColor(0xffaeb9c9);
            search.setPadding(h.dp(12),0,h.dp(12),0);
            StateListDrawable field=new StateListDrawable();
            field.addState(new int[]{android.R.attr.state_focused},h.rounded(0xff202c3c,0xffff5369,2,10));
            field.addState(new int[]{},h.rounded(0xff101720,0xff354358,1,10));
            search.setBackground(field);
            LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,h.dp(44));sp.bottomMargin=h.dp(6);top.addView(search,sp);
            count=h.label("",12); count.setPadding(h.dp(2),h.dp(4),h.dp(2),h.dp(6)); count.setTextColor(0xffaeb9c9); top.addView(count);
            list=new ListView(h); list.setId(View.generateViewId());
            list.setDivider(new ColorDrawable(Color.TRANSPARENT));list.setDividerHeight(h.dp(5));
            list.setSelector(h.listFocus()); list.setDrawSelectorOnTop(true); list.setItemsCanFocus(false);
            outer.addView(list,new LinearLayout.LayoutParams(-1,0,1));
            adapter=new BaseAdapter() {
                public int getCount(){return shown.size();}
                public Object getItem(int i){return shown.get(i);}
                public long getItemId(int i){return i;}
                public View getView(int i,View reusable,ViewGroup p){
                    Entry e=shown.get(i);
                    LinearLayout row;
                    TextView name, sub;
                    if(reusable instanceof LinearLayout){
                        row=(LinearLayout)reusable;name=(TextView)row.getChildAt(0);sub=(TextView)row.getChildAt(1);
                    }else{
                        row=h.column();row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setPadding(h.dp(12),h.dp(7),h.dp(12),h.dp(7));
                        name=h.label("",15);name.setTypeface(Typeface.DEFAULT,Typeface.BOLD);name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.END);name.setPadding(0,0,0,0);
                        sub=h.label("",12);sub.setMaxLines(1);sub.setEllipsize(TextUtils.TruncateAt.END);sub.setPadding(0,h.dp(2),0,0);
                        row.addView(name,new LinearLayout.LayoutParams(-1,-2));
                        row.addView(sub,new LinearLayout.LayoutParams(-1,-2));
                    }
                    row.setMinimumHeight(h.dp(52));
                    name.setText(e.title);sub.setText(e.sub);
                    sub.setVisibility(e.sub.isEmpty()?View.GONE:View.VISIBLE);
                    sub.setTextColor(e.selected?0xffffc5ce:0xffaeb9c9);
                    row.setBackground(e.selected?h.rounded(0xff432431,0xffb45164,1,9):h.rounded(0xff202a38,0xff2e3b4e,1,9));
                    return row;
                }
            };
            list.setAdapter(adapter);
            list.setOnItemClickListener((p,v,i,id)->{if(i>=0&&i<shown.size()&&pick!=null){selectedId=shown.get(i).id;pick.choose(shown.get(i));}});
            list.setOnKeyListener((v,k,e)->{
                if(e.getAction()!=KeyEvent.ACTION_DOWN)return false;
                if(k==KeyEvent.KEYCODE_PAGE_UP||k==KeyEvent.KEYCODE_CHANNEL_UP){page(-1);return true;}
                if(k==KeyEvent.KEYCODE_PAGE_DOWN||k==KeyEvent.KEYCODE_CHANNEL_DOWN){page(1);return true;}
                return false;
            });
            actions=new LinearLayout(h);actions.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams footer=new LinearLayout.LayoutParams(-1,h.dp(45));footer.topMargin=h.dp(6);outer.addView(actions,footer);
            previous=action(actions,"‹ Pagina",()->page(-1)); next=action(actions,"Pagina ›",()->page(1));
            action(actions,"Gereed",()->dialogDismiss());
            search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){filter(false);}public void afterTextChanged(Editable e){}});
            search.setOnEditorActionListener((v,id,event)->{if(shown.size()>0){list.requestFocus();list.setSelection(0);}return false;});
            dialog=new Dialog(h);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setContentView(outer);
            dialog.setOnDismissListener(d->{if(afterClose!=null&&!h.isFinishing()&&!h.isDestroyed())afterClose.run();});
        }
        void dialogDismiss(){dialog.dismiss();}
        Button action(LinearLayout row,String name,Runnable task){Button b=h.button(name,task);b.setTextSize(12);b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(h.dp(3),0,h.dp(3),0);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,h.dp(41),1);p.setMargins(h.dp(2),h.dp(2),h.dp(2),h.dp(2));row.addView(b,p);return b;}
        void addTools(LinearLayout bar){top.addView(bar,top.getChildCount()-1,new LinearLayout.LayoutParams(-1,h.dp(43)));}
        void show(){
            // Track lists only use the space they need; group lists retain a full viewport.
            dialog.show();
            Window w=dialog.getWindow();
            if(w!=null){
                int width=h.getResources().getDisplayMetrics().widthPixels;
                int height=h.getResources().getDisplayMetrics().heightPixels;
                int maxWidth=Math.min(width-h.dp(24),h.dp(compact?(h.wide()?620:460):(h.wide()?760:540)));
                int wanted=compact?190+Math.min(7,Math.max(1,shown.size()))*65:650;
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                w.setDimAmount(.60f);
                w.setLayout(Math.max(1,maxWidth),Math.max(1,Math.min(height-h.dp(32),h.dp(wanted))));
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
            list.requestFocus();list.setSelection(0);
            list.post(this::updatePaging);
        }
        void updatePaging(){
            if(!dialog.isShowing())return;
            int fullyVisible=Math.max(0,list.getLastVisiblePosition()-list.getFirstVisiblePosition()+1);
            // Do not hide page controls on a short landscape window that still scrolls.
            boolean few=compact&&shown.size()<=2&&shown.size()<=fullyVisible
                &&list.getChildCount()>0&&list.getChildAt(list.getChildCount()-1).getBottom()<=list.getHeight()-list.getPaddingBottom();
            previous.setVisibility(few?View.GONE:View.VISIBLE);
            next.setVisibility(few?View.GONE:View.VISIBLE);
        }
        void setEntries(List<Entry> rows,boolean keep){entries.clear();entries.addAll(rows);filter(keep);}
        void filter(boolean keep){String old=keep?selectedId:null;shown.clear();String q=search.getText().toString();for(Entry e:entries)if(e.matches(q))shown.add(e);adapter.notifyDataSetChanged();count.setText(shown.size()+" resultaten");int index=0;if(old!=null)for(int i=0;i<shown.size();i++)if(shown.get(i).id.equals(old)){index=i;break;}if(!shown.isEmpty())list.setSelection(index);if(dialog!=null&&dialog.isShowing())list.post(this::updatePaging);}
        void page(int delta){if(shown.isEmpty())return;int pos=list.getSelectedItemPosition();if(pos<0)pos=list.getFirstVisiblePosition();int step=Math.max(1,list.getLastVisiblePosition()-list.getFirstVisiblePosition());list.requestFocus();list.setSelection(Math.max(0,Math.min(shown.size()-1,pos+delta*step)));}
    }

    void groups(String kind,boolean pinMode){
        if(h.orderedGroups(kind).isEmpty()){new AlertDialog.Builder(h).setMessage("Nog geen groepen geladen. Kies Vernieuwen en probeer opnieuw.").setPositiveButton("OK",null).show();return;}
        final Picker p=new Picker((pinMode?"Rubrieken beginscherm":"Groepen beheren")+" · "+kind,"Zoek een groep, bijvoorbeeld België",false);
        final String[] modes={"Alles","Zichtbaar","Verborgen","★ Home"};
        final int[] mode={0};
        final LinearLayout filters=new LinearLayout(h);p.addTools(filters);
        final Runnable refresh=()->{
            ArrayList<Entry> rows=new ArrayList<>();
            for(String id:h.orderedGroups(kind)){
                boolean hidden=h.hidden(kind,id), starred=h.isPinned(kind,id);
                if((mode[0]==1&&hidden)||(mode[0]==2&&!hidden)||(mode[0]==3&&!starred))continue;
                rows.add(new Entry(id,(starred?"★  ":"")+h.groupName(kind,id),hidden?"Verborgen":"Zichtbaar",id,starred));
            }
            for(int i=0;i<filters.getChildCount();i++){Button b=(Button)filters.getChildAt(i);b.setBackground(i==mode[0]?h.selectedFocus():h.focus());}
            p.setEntries(rows,true);if(pinMode)p.count.setText(p.shown.size()+" resultaten · OK = vastpinnen of verwijderen");
        };
        for(int i=0;i<modes.length;i++){final int index=i;p.action(filters,modes[i],()->{mode[0]=index;refresh.run();});}
        LinearLayout tools=new LinearLayout(h);if(!pinMode)p.addTools(tools);
        p.action(tools,"Sorteren",()->new AlertDialog.Builder(h).setTitle("Groepsvolgorde").setItems(new String[]{"Alfabetisch A–Z","Originele providervolgorde"},(d,i)->{
            if(i==0){ArrayList<String> order=h.orderedGroups(kind);order.sort(Comparator.comparing(id->key(h.groupName(kind,id))));h.groupOrders.put(kind,order);}else h.groupOrders.remove(kind);
            h.saveGroups(kind);refresh.run();
        }).show());
        p.action(tools,"Meerdere tegelijk",()->{
            final ArrayList<String> ids=new ArrayList<>();for(Entry e:p.shown)ids.add(e.id);
            if(ids.isEmpty())return;
            new AlertDialog.Builder(h).setTitle(ids.size()+" gevonden groepen").setItems(new String[]{"Alle gevonden groepen tonen","Alle gevonden groepen verbergen"},(d,i)->{
                boolean hide=i==1;
                new AlertDialog.Builder(h).setTitle(hide?"Groepen verbergen?":"Groepen tonen?").setMessage("Dit geldt voor alle "+ids.size()+" resultaten van je huidige zoekopdracht en filter."+(hide?" Vastgepinde rubrieken worden ook van Home verwijderd.":"")).setNegativeButton("Annuleren",null).setPositiveButton("Bevestig",(x,y)->{
                    android.content.SharedPreferences.Editor edit=h.prefs.edit();for(String id:ids)edit.putBoolean(h.groupPref(kind,id),hide);edit.apply();
                    if(hide){h.pins.removeIf(pin->pin.kind.equals(kind)&&ids.contains(pin.id));h.savePins();}refresh.run();
                }).show();
            }).show();
        });
        p.pick=e->{
            String id=e.id;
            if(pinMode){h.togglePin(kind,id);refresh.run();p.list.requestFocus();return;}
            final String[] choices={h.isPinned(kind,id)?"★ Van beginscherm verwijderen":"☆ Op beginscherm zetten",h.hidden(kind,id)?"Groep tonen":"Groep verbergen","Naar bovenkant","Eén plaats omhoog","Eén plaats omlaag","Naar onderkant"};
            new AlertDialog.Builder(h).setTitle(h.groupName(kind,id)).setItems(choices,(d,i)->{
                if(i==0)h.togglePin(kind,id);
                else if(i==1){boolean hide=!h.hidden(kind,id);h.prefs.edit().putBoolean(h.groupPref(kind,id),hide).apply();if(hide&&h.isPinned(kind,id))h.togglePin(kind,id);}
                else {ArrayList<String> ids=h.orderedGroups(kind);int at=ids.indexOf(id);if(at>=0){int to=i==2?0:i==3?Math.max(0,at-1):i==4?Math.min(ids.size()-1,at+1):ids.size()-1;ids.remove(at);ids.add(to,id);h.groupOrders.put(kind,ids);h.saveGroups(kind);}}
                refresh.run();p.list.requestFocus();
            }).show();
        };
        p.afterClose=()->{if(!h.playing)h.render();};refresh.run();p.show();
    }

    private static String langCode(String raw){if(raw==null||raw.isEmpty()||raw.equalsIgnoreCase("und"))return "";String s=raw.toLowerCase(Locale.ROOT).replace('_','-');String prefix=s.split("-",2)[0];switch(prefix){case "dut":case "nld":return "nl";case "eng":return "en";case "fre":case "fra":return "fr";case "ara":return "ar";case "ger":case "deu":return "de";case "spa":return "es";case "tur":return "tr";default:return s;}}
    private static String language(String raw){String code=langCode(raw);if(code.isEmpty())return "Onbekende taal";String name=Locale.forLanguageTag(code).getDisplayLanguage(new Locale("nl"));if(name.isEmpty())return code;return name.substring(0,1).toUpperCase(new Locale("nl"))+name.substring(1);}
    private static int priority(String raw){String code=langCode(raw);return code.startsWith("nl")?0:code.startsWith("en")?1:2;}
    private static final String AUDIO="preferred_audio_29", TEXT="preferred_text_29";
    static void applyPreferences(MainActivity h,ExoPlayer player){
        TrackSelectionParameters.Builder b=player.getTrackSelectionParameters().buildUpon();
        String audio=h.prefs.getString(AUDIO,""), text=h.prefs.getString(TEXT,"");
        if(!audio.isEmpty())b.setPreferredAudioLanguage(audio);
        if(text.equals("off"))b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true);
        else if(!text.isEmpty())b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT,false).setPreferredTextLanguage(text);
        player.setTrackSelectionParameters(b.build());
    }
    private static final class Track {
        final String id, lang, title, detail; final TrackSelectionOverride override; final boolean selected;
        Track(String id,String lang,String title,String detail,TrackSelectionOverride override,boolean selected){this.id=id;this.lang=lang;this.title=title;this.detail=detail;this.override=override;this.selected=selected;}
    }
    void tracks(int type){
        final ExoPlayer active=h.player;if(active==null)return;boolean cc=type==C.TRACK_TYPE_TEXT;
        final Picker p=new Picker(cc?"Ondertiteling":"Audio","Zoek op taal",true);
        final ArrayList<Track> tracks=new ArrayList<>();int serial=0;
        for(Tracks.Group g:active.getCurrentTracks().getGroups())if(g.getType()==type){
            for(int i=0;i<g.length;i++)if(g.isTrackSupported(i)){
                Format f=g.getTrackFormat(i);String lang=langCode(f.language);String name=language(f.language);String label=f.label==null?"":f.label;
                int n=++serial;String detail=(label.isEmpty()?"":label+" · ")+"Track "+n;
                tracks.add(new Track("track"+n,lang,name,detail,new TrackSelectionOverride(g.getMediaTrackGroup(),i),g.isTrackSelected(i)));
            }
        }
        tracks.sort(Comparator.comparingInt((Track t)->priority(t.lang)).thenComparing(t->key(t.title)));
        ArrayList<Entry> rows=new ArrayList<>();boolean disabled=active.getTrackSelectionParameters().disabledTrackTypes.contains(type);
        if(cc)rows.add(new Entry("off","Uit",disabled?"Geselecteerd":"Geen ondertitels","off",disabled));
        boolean auto=h.prefs.getString(cc?TEXT:AUDIO,"").isEmpty()&&active.getTrackSelectionParameters().overrides.values().stream().noneMatch(o->o.getType()==type);rows.add(new Entry("auto","Automatisch","Standaardkeuze van de stream","default",auto&&!disabled));
        for(Track t:tracks)rows.add(new Entry(t.id,(t.selected?"✓  ":"")+t.title,t.detail,t.lang,t.selected));
        p.pick=e->{
            if(h.player!=active){p.dialogDismiss();return;}
            TrackSelectionParameters.Builder b=active.getTrackSelectionParameters().buildUpon().clearOverridesOfType(type);
            String pref=cc?TEXT:AUDIO;
            if(e.id.equals("off")){b.setTrackTypeDisabled(type,true);h.prefs.edit().putString(pref,"off").apply();}
            else if(e.id.equals("auto")){b.setTrackTypeDisabled(type,false);if(cc)b.setPreferredTextLanguage(null);else b.setPreferredAudioLanguage(null);h.prefs.edit().remove(pref).apply();}
            else {for(Track t:tracks)if(t.id.equals(e.id)){b.setTrackTypeDisabled(type,false).setOverrideForType(t.override);if(cc)b.setPreferredTextLanguage(t.lang.isEmpty()?null:t.lang);else b.setPreferredAudioLanguage(t.lang.isEmpty()?null:t.lang);h.prefs.edit().putString(pref,t.lang).apply();break;}}
            active.setTrackSelectionParameters(b.build());p.dialogDismiss();
        };
        p.setEntries(rows,false);p.show();p.count.setText(tracks.isEmpty()?(cc?"Geen ondertitels in deze stream":"Geen extra audiotracks in deze stream"):tracks.size()+" beschikbare tracks · taalvoorkeur wordt onthouden");
    }
}
