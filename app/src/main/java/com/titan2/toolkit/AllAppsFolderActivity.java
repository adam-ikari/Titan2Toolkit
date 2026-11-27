package com.titan2.toolkit;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.LinearLayout;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 点击抽屉里的文件夹条目时由 Launcher 启动，展示并启动文件夹内的应用。 */
public final class AllAppsFolderActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 系统标题栏会盖住列表前两项；自己画一个表头
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        String folderId = AllAppsFolders.folderIdFromIntent(getIntent());

        ListView list = new ListView(this);
        list.setBackgroundColor(Color.parseColor("#222222"));
        List<String> packages = folderPackages(folderId);
        list.setAdapter(new ArrayAdapter<String>(this,
                android.R.layout.simple_list_item_1, packages) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                TextView text = view.findViewById(android.R.id.text1);
                text.setTextColor(Color.WHITE);
                text.setText(appLabel(getItem(position)));
                return view;
            }
        });
        list.setOnItemClickListener((AdapterView<?> parent, View view, int position, long id) -> {
            String pkg = packages.get(position);
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
            }
        });
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        TextView header = new TextView(this);
        header.setText(folderName(folderId));
        header.setTextColor(Color.WHITE);
        header.setTextSize(20);
        header.setPadding(40, 30, 40, 30);
        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Button close = new Button(this);
        close.setText("关闭");
        close.setOnClickListener(v -> finish());
        root.addView(close, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
    }

    private AllAppsFolders.Folder findFolder(String id) {
        if (id == null) {
            return null;
        }
        for (AllAppsFolders.Folder folder : AllAppsFolders.loadLocal(this)) {
            if (id.equals(folder.id)) {
                return folder;
            }
        }
        return null;
    }

    private String folderName(String id) {
        AllAppsFolders.Folder folder = findFolder(id);
        return folder == null ? "文件夹" : folder.name;
    }

    private List<String> folderPackages(String id) {
        AllAppsFolders.Folder folder = findFolder(id);
        return folder == null ? new ArrayList<>() : new ArrayList<>(folder.packages);
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            return pm.getApplicationLabel(info).toString() + "\n" + pkg;
        } catch (Throwable t) {
            return pkg;
        }
    }
}
