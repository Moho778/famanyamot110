import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = { "Content-Type": "application/json" };

Deno.serve(async (req) => {
  const botToken = Deno.env.get("TELEGRAM_BOT_TOKEN");
  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  if (req.method === "GET") {
    const setupSecret = Deno.env.get("TELEGRAM_SETUP_SECRET");
    const supplied = new URL(req.url).searchParams.get("setup");
    if (!setupSecret || supplied !== setupSecret || !botToken || !supabaseUrl) {
      return new Response("Not found", { status: 404 });
    }
    const webhookSecret = Deno.env.get("TELEGRAM_WEBHOOK_SECRET");
    if (!webhookSecret) return Response.json({ ok: false, error: "Missing webhook secret" }, { status: 500 });
    const webhookUrl = `${supabaseUrl}/functions/v1/telegram-channel`;
    const result = await fetch(`https://api.telegram.org/bot${botToken}/setWebhook`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ url: webhookUrl, secret_token: webhookSecret, allowed_updates: ["channel_post"] }),
    });
    const payload = await result.json();
    return Response.json({ ok: Boolean(payload.ok), description: payload.description ?? "Webhook setup finished" });
  }
  if (req.method !== "POST") return new Response("Method not allowed", { status: 405 });
  const expectedSecret = Deno.env.get("TELEGRAM_WEBHOOK_SECRET");
  if (!expectedSecret || req.headers.get("x-telegram-bot-api-secret-token") !== expectedSecret) {
    return new Response("Unauthorized", { status: 401 });
  }

  try {
    const update = await req.json();
    const message = update.channel_post;
    const chat = message?.chat;
    const channelUsername = typeof chat?.username === "string" ? chat.username.toLowerCase() : null;
    const channelKeys: Record<string, string> = {
      "famanyamot110": "famanyamot110",
      "famanyamot128": "famanyamot128",
    };
    const channelKey = channelUsername ? channelKeys[channelUsername] : undefined;

    const media = message?.audio ?? message?.voice ??
      (message?.document && (
        message.document.mime_type?.startsWith("audio/") ||
        /\.(mp3|m4a|aac|ogg|opus|wav|flac)$/i.test(message.document.file_name ?? "")
      ) ? message.document : null);

    console.log("Telegram channel diagnostic", JSON.stringify({
      update_type: Object.keys(update ?? {}).filter((key) => key !== "update_id"),
      chat_id: chat?.id ? String(chat.id) : null,
      chat_type: chat?.type ?? null,
      chat_username: channelUsername,
      chat_title: chat?.title ?? null,
      message_id: message?.message_id ?? null,
      channel_recognized: Boolean(channelKey),
      media_kind: message?.audio ? "audio" : message?.voice ? "voice" : message?.document ? "document" : "other",
      media_mime_type: message?.audio?.mime_type ?? message?.voice?.mime_type ?? message?.document?.mime_type ?? null,
      media_file_name: message?.document?.file_name ?? null,
      media_detected_as_audio: Boolean(media?.file_id),
    }));

    if (!chat || !channelKey) {
      return Response.json({
        ok: true,
        ignored: "not a configured channel",
        diagnostic: { chat_username: channelUsername, chat_id: chat?.id ? String(chat.id) : null },
      });
    }

    if (!media?.file_id) return Response.json({ ok: true, ignored: "no audio" });
    if (media.file_size && media.file_size > 20 * 1024 * 1024) {
      return Response.json({ ok: true, ignored: "file exceeds Telegram bot download limit" });
    }

    const botToken = Deno.env.get("TELEGRAM_BOT_TOKEN");
    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    if (!botToken || !supabaseUrl || !serviceKey) throw new Error("Missing server configuration");

    const db = createClient(supabaseUrl, serviceKey);
    const chatId = String(message.chat.id);
    const messageId = Number(message.message_id);

    const { data: alreadyImported, error: lookupError } = await db
      .from("telegram_imports").select("id").eq("chat_id", chatId).eq("message_id", messageId).maybeSingle();
    if (lookupError) throw lookupError;
    if (alreadyImported) return Response.json({ ok: true, duplicate: true });

    const fileInfoResponse = await fetch(`https://api.telegram.org/bot${botToken}/getFile?file_id=${encodeURIComponent(media.file_id)}`);
    const fileInfo = await fileInfoResponse.json();
    if (!fileInfo.ok || !fileInfo.result?.file_path) throw new Error("Telegram file lookup failed");

    const downloadResponse = await fetch(`https://api.telegram.org/file/bot${botToken}/${fileInfo.result.file_path}`);
    if (!downloadResponse.ok) throw new Error("Telegram audio download failed");
    const audioBlob = await downloadResponse.blob();

    const rawName = media.file_name || media.title || `telegram-${messageId}.${message.voice ? "ogg" : "mp3"}`;
    const safeName = rawName.normalize("NFKC").replace(/[^\p{L}\p{N}._-]+/gu, "_").slice(0, 100);
    const extension = safeName.includes(".") ? safeName.split(".").pop() : (media.mime_type === "audio/ogg" ? "ogg" : "mp3");
    const storagePath = `telegram/${chatId.replace(/-/g, "m")}-${messageId}.${extension}`;
    const contentType = media.mime_type || (message.voice ? "audio/ogg" : "audio/mpeg");

    const { error: uploadError } = await db.storage.from("tracks").upload(storagePath, audioBlob, {
      contentType, upsert: true,
    });
    if (uploadError) throw uploadError;

    const title = (message.caption || media.title || rawName.replace(/\.[^.]+$/, "") || `مداحی تلگرام ${messageId}`).slice(0, 200);
    const { data: track, error: trackError } = await db.from("tracks").insert({
      title, storage_path: storagePath, submitted_by: null, status: "approved",
      channel_key: channelKey,
    }).select("id").single();
    if (trackError) {
      await db.storage.from("tracks").remove([storagePath]);
      throw trackError;
    }

    const { error: logError } = await db.from("telegram_imports").insert({
      chat_id: chatId, message_id: messageId, track_id: track.id,
    });
    if (logError) throw logError;

    return Response.json({ ok: true, imported: true, track_id: track.id });
  } catch (error) {
    console.error("Telegram import failed:", error?.message ?? error);
    return Response.json({ ok: false, error: "Import failed" }, { status: 500 });
  }
});

// Trigger automated deployment with the confirmed Supabase CLI --yes flag.
