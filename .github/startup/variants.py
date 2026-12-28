# Applies one experimental change to the sources: only to measure how much it would help
import re, sys
P = 'sofbus24/src/main/java/bg/znestorov/sofbus24/'
variant = sys.argv[1]
parts = {'all': ['libs', 'loading', 'tabs']}.get(variant, [variant])


def edit(path, *changes):
    text = open(path, encoding='utf-8').read()
    for old, new in changes:
        text, count = re.subn(old, lambda m: new, text, flags=re.S)
        assert count >= 1, (path, old)
    open(path, 'w', encoding='utf-8').write(text)


debug = 'debuggable false\n            profileable true'
if 'r8' in parts:
    debug += "\n            minifyEnabled true\n            proguardFiles getDefaultProguardFile('proguard-android-optimize.txt'), 'r8.txt'"
    open('sofbus24/r8.txt', 'w').write('-keep class bg.znestorov.** { *; }\n-keepattributes *\n-dontobfuscate\n-dontwarn **\n')
edit('sofbus24/build.gradle', (r'    buildTypes \{', '    buildTypes {\n        debug {\n            ' + debug + '\n        }'))

if 'libs' in parts:
    edit('sofbus24/build.gradle',
         (r'[^\n]*coreLibraryDesugaring[^\n]*\n', ''), (r'[^\n]*multidex[^\n]*\n', ''), (r'[^\n]*multiDexEnabled[^\n]*\n', ''),
         (r'[^\n]*com\.google\.android\.material[^\n]*\n', ''), (r'[^\n]*lifecycle-process[^\n]*\n', ''))
    edit(P + 'navigation/NavDrawerArrayAdapter.java', (r'= List\.of\(', '= java.util.Arrays.asList('))
    edit(P + 'permissions/PermissionsUtils.java',
         (r'import androidx\.lifecycle\.ProcessLifecycleOwner;', ''), (r'import bg\.znestorov\.sofbus24\.utils\.activity\.AppLifecycleListener;', ''),
         (r'    public static AppLifecycleListener addLifecycleObserver\(.*?\n    \}\n', ''),
         (r'    public static void removeLifecycleObserver\(.*?\n    \}\n', ''))
    import os
    os.remove(P + 'utils/activity/AppLifecycleListener.java')

if 'loading' in parts:
    edit(P + 'main/HomeScreenSelect.java',
         (r'        setContentView\(R\.layout\.activity_home_screen_select\);',
          '        boolean chosen = NavDrawerHomeScreenPreferences.isUserHomeScreenChosen(this);\n'
          '        if (chosen) setContentView(new android.widget.FrameLayout(this)); else setContentView(R.layout.activity_home_screen_select);'),
         (r'        // Check if the home screen box view should be visible or not\n',
          '        if (NavDrawerHomeScreenPreferences.isUserHomeScreenChosen(context)) {\n'
          '            processAppStartUp(savedInstanceState, isFirstTimeStart);\n            return;\n        }\n'),
         (r'MetroLoadStations\.getInstance\(context\);', ''), (r'DroidTransLoadInfo\.getInstance\(context\);', ''),
         (r'\n\s*\|\| !MetroLoadStations\.isInstanceCreated\(\)\n\s*\|\| !DroidTransLoadInfo\.isInstanceCreated\(\)', ''))
    edit(P + 'databases/Sofbus24DataSource.java',
         (r': stationsColumns\)', ': new String[]{stationsColumns[0]})'), (r': vehiclesColumns\)', ': new String[]{vehiclesColumns[0]})'),
         (r': droidTransColumns\)', ': new String[]{droidTransColumns[0]})'))
    edit(P + 'entity/GlobalEntity.java',
         (r'        if \(HmsUtils\.isGms\(\)\) \{', '    }\n\n    private boolean checked;\n\n    private void check() {\n        if (checked) return;\n        checked = true;\n        if (HmsUtils.isGms()) {'),
         (r'        return areServicesAvailable;', '        check();\n        return areServicesAvailable;'),
         (r'        return isGoogleStreetViewAvailable;', '        check();\n        return isGoogleStreetViewAvailable;'))

if 'tabs' in parts:
    edit(P + 'home/screen/Sofbus24Fragment.java', (r'Constants\.GLOBAL_PARAM_HOME_TABS_COUNT - 1\);', '1);'))
    edit(P + 'schedule/ScheduleFragment.java', (r'setOffscreenPageLimit\(2\);', 'setOffscreenPageLimit(1);'))
