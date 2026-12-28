// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android
import org.fcitx.fcitx5.android.input.adaptive.FloatingKeyboardPlacement as Placement
import org.fcitx.fcitx5.android.input.adaptive.FloatingLayoutProfiles as Profiles
import org.junit.Assert.*
import org.junit.Test
class FloatingKeyboardPlacementTest {
    @Test fun phoneAndTabletUseTheSameCornerAndLockProtocol() {
        fun min(width: Int) = Profiles.minimumWidthPx(width) { it }
        assertEquals(220, min(320))
        assertEquals(280, min(900))
        assertEquals(190, min(190))
        val handle = Placement.Rect(108f, 250f, 172f, 298f)
        val edges = Placement.resizeEdges(274f, 6f, 280, 298, handle, 9, 28)
        val next = Placement.resize(Placement.Rect(20f, 0f, 300f, 298f), edges, -100f, 100f,
            320f, 0f, 640f, min(320).toFloat(), (Profiles.MIN_HEIGHT_DP + 96).toFloat())
        assertEquals(Placement.Rect(20f, 82f, 240f, 298f), next)
        val locked = Profiles.lockMeasuredSize(Profiles.Snapshot(), 220, 120)
        assertEquals(220, locked.widthDp)
        assertEquals(120, locked.keysHeightDp)
        assertEquals(0, Placement.resizeEdges(142f, 289f, 280, 298, handle, 9, 28))
    }

    @Test fun resizeRimLeavesEdgeLettersAndDragGripFree() {
        val handle = Placement.Rect(108f, 250f, 172f, 298f)
        fun hit(x: Int, y: Int) = Placement.resizeEdges(x.toFloat(), y.toFloat(), 280, 298, handle, 6, 22)
        assertEquals(0, hit(14, 70))
        assertEquals(0, hit(266, 190))
        assertEquals(0, hit(140, 292))
        assertEquals(0, hit(-1, 240))
        assertEquals(1, hit(2, 75))
        assertEquals(2, hit(278, 190))
        assertEquals(4, hit(140, 2))
        assertEquals(5, hit(1, 1))
        assertEquals(6, hit(279, 1))
        assertEquals(8, hit(90, 284))
        assertEquals(9, hit(20, 278))
        assertEquals(10, hit(260, 278))
    }
    @Test fun dragClampsAllEdgesAndReservesPreeditAndNavigationOutsideKeyboard() {
        val b=Placement.bounds(2400,1080,1000,500,40,30)
        assertEquals(Placement.Point(700f,550f),b.point(Placement.Position()))
        assertEquals(Placement.Point(0f,40f),b.point(b.position(-300f,-200f)))
        assertEquals(Placement.Point(1400f,550f),b.point(b.position(9000f,9000f)))
    }
    @Test fun savedFractionsRemainVisibleAfterRotationAndTinyViewport() {
        val saved=Placement.bounds(2400,1080,1000,500,40,30).position(1200f,100f)
        val next=Placement.bounds(1080,2400,900,700,60,40)
        val p=next.point(saved)
        assertTrue(p.x in 0f..180f && p.y in 60f..1660f)
        assertEquals(Placement.Point(0f,0f),Placement.bounds(1,1,1000,1000,40,30).point(saved))
    }
    @Test fun corruptPositionsNeverProduceNaNOrLeaveViewport() {
        val b=Placement.bounds(1000,800,600,400,20,0)
        assertEquals(Placement.Point(200f,400f),b.point(Placement.Position(Float.NaN,Float.POSITIVE_INFINITY)))
        assertEquals(Placement.Point(400f,20f),b.point(Placement.Position(9f,-9f)))
    }
    @Test fun cornersMoveEachAxisIndependentlyAndKeepOppositeCorner() {
        val start=Placement.Rect(300f,300f,900f,700f)
        for (corner in listOf(5,6,9,10)) {
            val dx=if(corner and 1!=0) -90f else 90f
            val dy=if(corner and 4!=0) -40f else 40f
            val r=Placement.resize(start,corner,dx,dy,1600f,0f,1200f,280f,160f)
            assertEquals(690f,r.width,0f); assertEquals(440f,r.height,0f)
            assertEquals(if(corner and 1!=0) start.right else start.left,if(corner and 1!=0) r.right else r.left,0f)
            assertEquals(if(corner and 4!=0) start.bottom else start.top,if(corner and 4!=0) r.bottom else r.top,0f)
            val inner=Placement.resize(start,corner,-dx,-dy,1600f,0f,1200f,280f,160f)
            assertEquals(510f,inner.width,0f); assertEquals(360f,inner.height,0f)
            assertEquals(if(corner and 1!=0) start.right else start.left,if(corner and 1!=0) inner.right else inner.left,0f)
            assertEquals(if(corner and 4!=0) start.bottom else start.top,if(corner and 4!=0) inner.bottom else inner.top,0f)
        }
        val vertical=Placement.resize(start,4,0f,-80f,1600f,0f,1200f,280f,160f)
        assertEquals(start.width,vertical.width,0f);assertEquals(480f,vertical.height,0f)
    }
    @Test fun cornerAxesClampIndependentlyWithoutFlipping() {
        val start=Placement.Rect(300f,300f,900f,700f)
        val inner=Placement.resize(start,5,1000f,1000f,1600f,0f,1200f,280f,160f)
        assertEquals(Placement.Rect(620f,540f,900f,700f),inner)
        val outer=Placement.resize(start,5,-1000f,-100f,1600f,0f,1200f,280f,160f)
        assertEquals(Placement.Rect(0f,200f,900f,700f),outer)
    }
    @Test fun minimumIsLimitedBySpaceOnTheAnchoredSide() {
        val start=Placement.Rect(0f,0f,180f,100f)
        assertEquals(Placement.Rect(0f,0f,180f,100f),
            Placement.resize(start,5,500f,500f,1000f,0f,800f,280f,160f))
    }
    @Test fun resizedCornerPositionCanBeRestored() {
        val rect=Placement.resize(Placement.Rect(300f,300f,900f,700f),5,-90f,-40f,1600f,0f,1200f,280f,160f)
        val bounds=Placement.bounds(1600,1200,rect.width.toInt(),rect.height.toInt(),0,0)
        val restored=bounds.point(bounds.position(rect.left,rect.top))
        assertEquals(rect.left,restored.x,.001f); assertEquals(rect.top,restored.y,.001f)
    }
    @Test fun resizeSurvivesViewportChangingBelowPreviousRectangle() {
        val previous = Placement.Rect(400f, 200f, 900f, 600f)
        for (corner in listOf(5,6,9,10)) {
            val r = Placement.resize(previous, corner, 40f, -40f, 200f, 650f, 700f, 280f, 160f)
            assertTrue(r.left in 0f..200f && r.right in r.left..200f)
            assertTrue(r.top in 650f..700f && r.bottom in r.top..700f)
        }
    }
    @Test fun resizeHandlesCollapsedAndNonFiniteViewport() {
        val previous = Placement.Rect(0f, 0f, 400f, 300f)
        val r = Placement.resize(previous, 5, Float.NaN, Float.POSITIVE_INFINITY, 0f, 0f, 0f, 280f, 160f)
        assertEquals(Placement.Rect(0f, 0f, 0f, 0f), r)
    }
}
