# F-Droid submission

Publish the signed GitHub Release first. Fork fdroiddata on GitLab, copy
`com.miklushov.wordwisp.yml` to its `metadata/` directory, and open a merge
request. The fdroiddata pipeline should build `v0.5.0` unsigned and verify the
GitHub APK against that build. Fastlane metadata is already in the app repo.
[F-Droid submission guide](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/)

`StoreShotsTest` renders the phone screenshots and the 1024 × 500 feature
graphics into the Fastlane folders, in both languages from the `play` flavor;
without the property it writes nothing. The eight screenshots are 1080 × 1920
posters: the real app in a phone under a headline, in the color of the
difficulty that the poster names.

```sh
sh ./gradlew --no-daemon :app:testPlayDebugUnitTest --tests '*StoreShots*' --rerun -Dwordwisp.storeShots=true
```

Android rendered the 512 × 512 icon directly from the adaptive launcher drawable.

The stock SDK provisioner lists packages through API and Build-Tools 33 and
allows Gradle to install newer packages. F-Droid's transparency log lists
Gradle 9.6.0 with the checksum pinned by this repo. Confirm that the runner
can fetch platform 37.1 and Build-Tools 37.0.0 and resolve AGP 9.5.3. Aurora
Store has adopted AGP 9.5.3 upstream, and Fennec's build script explicitly
handles installing platform 37.1. Wordwisp still needs a passing fdroiddata CI build.
[SDK provisioner](https://gitlab.com/fdroid/fdroidserver/-/raw/master/buildserver/provision-android-sdk),
[Gradle transparency log](https://gitlab.com/fdroid/gradle-transparency-log/-/raw/master/checksums.json),
[Aurora Store source](https://gitlab.com/AuroraOSS/AuroraStore/),
[Fennec build script](https://gitlab.com/relan/fennecbuild/-/blob/master/build.sh),
[fdroiddata CI](https://gitlab.com/fdroid/fdroiddata/-/raw/master/.gitlab-ci.yml)
