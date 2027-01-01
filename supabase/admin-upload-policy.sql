-- Run once in Supabase SQL Editor to allow the signed-in admin to upload review files.
-- No shared upload password or service-role key is exposed in the app.
drop policy if exists "Admins can upload private submissions" on storage.objects;
create policy "Admins can upload private submissions"
on storage.objects for insert to authenticated
with check (
  bucket_id = 'newbucket'
  and exists (
    select 1 from public.profiles p
    where p.id = auth.uid() and p.role = 'admin'
  )
);
