package com.moho778.famanyamat;

import android.Manifest;
import android.media.MediaMetadataRetriever;
import android.os.ParcelFileDescriptor;
import android.content.ContentUris;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

@CapacitorPlugin(
    name = "LocalAudioLibrary",
    permissions = {
        @Permission(alias = "audioModern", strings = { Manifest.permission.READ_MEDIA_AUDIO }),
        @Permission(alias = "audioLegacy", strings = { Manifest.permission.READ_EXTERNAL_STORAGE })
    }
)
public class LocalAudioPlugin extends Plugin {
    private String audioPermissionAlias() {
        return Build.VERSION.SDK_INT >= 33 ? "audioModern" : "audioLegacy";
    }

    @PluginMethod
    public void scan(PluginCall call) {
        String alias = audioPermissionAlias();
        if (getPermissionState(alias) != com.getcapacitor.PermissionState.GRANTED) {
            requestPermissionForAlias(alias, call, "scanAfterPermission");
            return;
        }
        call.resolve(queryAudio());
    }

    @PermissionCallback
    private void scanAfterPermission(PluginCall call) {
        String alias = audioPermissionAlias();
        if (getPermissionState(alias) != com.getcapacitor.PermissionState.GRANTED) {
            call.reject("برای اسکن فایل‌های صوتی باید اجازهٔ دسترسی به موسیقی گوشی را بدهی.");
            return;
        }
        call.resolve(queryAudio());
    }

    private JSObject queryAudio() {
        JSArray items = new JSArray();
        Uri collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] projection = {
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DATE_ADDED
        };
        String selection = null;
        String sort = MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC";
        try (Cursor cursor = getContext().getContentResolver().query(collection, projection, selection, null, sort)) {
            if (cursor != null) {
                int idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
                int titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
                int artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
                int nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME);
                int durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
                int sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE);
                int mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE);
                int dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED);
                while (cursor.moveToNext()) {
                    long id = cursor.getLong(idCol);
                    JSObject item = new JSObject();
                    item.put("id", id);
                    item.put("title", cursor.getString(titleCol));
                    item.put("artist", cursor.getString(artistCol));
                    item.put("name", cursor.getString(nameCol));
                    item.put("duration", cursor.getLong(durationCol));
                    item.put("size", cursor.getLong(sizeCol));
                    item.put("mimeType", cursor.getString(mimeCol));
                    item.put("dateAdded", cursor.getLong(dateAddedCol) * 1000L);
                    items.put(item);
                }
            }
        } catch (Exception error) {
            JSObject result = new JSObject();
            result.put("items", items);
            result.put("error", error.getMessage());
            return result;
        }
        JSObject result = new JSObject();
        result.put("items", items);
        result.put("count", items.length());
        return result;
    }


    @PluginMethod
    public void getArtwork(PluginCall call) {
        String idValue = call.getString("id");
        if (idValue == null) {
            call.reject("شناسهٔ فایل صوتی ارسال نشده است.");
            return;
        }
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            long id = Long.parseLong(idValue);
            Uri source = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
            try (ParcelFileDescriptor descriptor = getContext().getContentResolver().openFileDescriptor(source, "r")) {
                if (descriptor == null) throw new IllegalStateException("فایل صوتی قابل خواندن نیست.");
                retriever.setDataSource(descriptor.getFileDescriptor());
                byte[] picture = retriever.getEmbeddedPicture();
                if (picture == null || picture.length == 0) {
                    JSObject empty = new JSObject();
                    empty.put("path", "");
                    call.resolve(empty);
                    return;
                }
                String extension = "jpg";
                if (picture.length > 8 && (picture[0] & 0xff) == 0x89 && picture[1] == 0x50 && picture[2] == 0x4e && picture[3] == 0x47) extension = "png";
                File target = File.createTempFile("faman-cover-", "." + extension, getContext().getCacheDir());
                try (FileOutputStream output = new FileOutputStream(target)) {
                    output.write(picture);
                }
                JSObject result = new JSObject();
                result.put("path", Uri.fromFile(target).toString());
                call.resolve(result);
            }
        } catch (Exception error) {
            call.reject("خواندن کاور فایل ناموفق بود: " + error.getMessage(), error);
        } finally {
            try { retriever.release(); } catch (Exception ignored) {}
        }
    }

    @PluginMethod
    public void copyToCache(PluginCall call) {
        String idValue = call.getString("id");
        if (idValue == null) {
            call.reject("شناسهٔ فایل صوتی ارسال نشده است.");
            return;
        }
        try {
            long id = Long.parseLong(idValue);
            Uri source = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
            String name = call.getString("name", "audio");
            String extension = MimeTypeMap.getFileExtensionFromUrl(name);
            if (extension == null || extension.isEmpty()) extension = "audio";
            File target = File.createTempFile("faman-audio-", "." + extension, getContext().getCacheDir());
            try (InputStream input = getContext().getContentResolver().openInputStream(source);
                 FileOutputStream output = new FileOutputStream(target)) {
                if (input == null) throw new IllegalStateException("فایل صوتی قابل خواندن نیست.");
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            }
            JSObject result = new JSObject();
            result.put("path", Uri.fromFile(target).toString());
            result.put("name", name);
            call.resolve(result);
        } catch (Exception error) {
            call.reject("خواندن فایل صوتی ناموفق بود: " + error.getMessage(), error);
        }
    }
}
