[object Object]

## Tasks category diagnostic and release 0.1.120 (2026-12-12)

- Added a user-triggered diagnostic copy action to the Kartkówki filter. It reports cached task totals, normalized kind counts, resolved category label counts, and unresolved/empty category count. It excludes task text, subjects, teacher names, dates, and Librus record IDs.
- The report reflects normalized cache state only. It does not expose raw `/HomeWorks` or `/HomeWorks/Categories` responses and cannot by itself distinguish a missing upstream category reference from a resolver failure.
- Source commits: `796fe00c77feabbaa9f87ddf6c2c6268d9561cfb`, `2b6acc1157eba67a7e840a0e13b01044cca20cf4`, `0be9c1b0bada7e34f3ac29fa5ff9f4a5682f35fa`, `1bd7ae879a9e0ce02dff6752a15dae6c2cd4e707`, `fb005d39a93e052a1547f60cd31341c936bcb3e6`; documentation commit `7ab335e64ca9901a33cec21240c4b6d17305d01a`.
- Android CI #1671 (run ID `49009865854`) passed `assembleDebug` and `testDebugUnitTest` for source commit `da5da16b6724b8dba60bcaaff645e310c205eb5c`.
- Production target: `0.1.120`, versionCode `125`, tag `v0.1.120`. The preceding stable release `v0.1.119` was verified. The version bump and changelog commits are `f3a4e1b817d04ccc219947eb6cfe2fb24c7b76ab` and `d9b92df5481a7c68fb688756d153687d8e839be0`.
- Real-device verification remains pending. CI success validates build/tests only; category behavior still needs evidence from the user's Librus account.
