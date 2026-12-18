package com.miklushov.wordwisp

import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class F34BytesTest {
    @Test fun foldedSaveBytesStayStable() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("bytes", 0)
        val store = ProgressStore(prefs, "ru")
        val engine = app.assets.readEngine("ru")
        val board = engine.daily(Tier.MEDIUM, 123)
        val run = BloomRun.start(engine, 123, 123)
        val lines = buildList {
            for (chaos in listOf(false, true)) {
                add(board.encode(chaos))
                for (paid in listOf(false, true)) {
                    val hints = if (paid) setOf(run.stage.words.first().cells().first()) else emptySet()
                    store.saveBloom(BloomSave(run.copy(chaotic = chaos, hinted = hints), Stamp(123, 10, 1)), false, null)
                    add(prefs.getString("ru:bloom-run", null)!!)
                }
            }
        }
        assertEquals("""
["MEDIUM","алузбк","блузка",[["блузка",4,0,0],["указ",2,5,1],["клуб",2,3,0],["куб",3,2,1],["зуб",0,6,1],["блуза",0,3,0],["бак",0,3,1]],[],[],9,0,120254,2]
[123,[1,"START","илст",[["лист",0,0,0],["лис",-1,1,1]],["лист","лис"],[],["илст"],["лист","лис"],11,1],123,0.5,0,123,0,[],[],0,"",0,null,123,10,[],1,false,"MEDIUM"]
[123,[1,"START","илст",[["лист",0,0,0],["лис",-1,1,1]],["лист","лис"],[],["илст"],["лист","лис"],11,1],123,0.5,0,123,0,[],[],0,"",0,null,123,10,[],1,false,"MEDIUM",false,[[0,0]]]
["MEDIUM","алузбк","блузка",[["блузка",4,0,0],["указ",2,5,1],["клуб",2,3,0],["куб",3,2,1],["зуб",0,6,1],["блуза",0,3,0],["бак",0,3,1]],[],[],9,0,120254,2,true]
[123,[1,"START","илст",[["лист",0,0,0],["лис",-1,1,1]],["лист","лис"],[],["илст"],["лист","лис"],11,1],123,0.5,0,123,0,[],[],0,"",0,null,123,10,[],1,false,"MEDIUM",true,[]]
[123,[1,"START","илст",[["лист",0,0,0],["лис",-1,1,1]],["лист","лис"],[],["илст"],["лист","лис"],11,1],123,0.5,0,123,0,[],[],0,"",0,null,123,10,[],1,false,"MEDIUM",true,[[0,0]]]
""".trim().lines(), lines)
    }
}
