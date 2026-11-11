package app.openvideoai

import android.app.Application
import app.openvideoai.data.store.ProjectStore
import app.openvideoai.data.store.SettingsStore

class OvaiApp : Application() {
    lateinit var settings: SettingsStore; private set
    lateinit var projects: ProjectStore; private set
    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        projects = ProjectStore(filesDir.resolve("projects"))   // app-private: other apps cannot read projects
    }
}
