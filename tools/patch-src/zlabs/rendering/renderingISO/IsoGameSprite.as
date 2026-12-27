package zlabs.rendering.renderingISO
{
   import as3isolib.core.as3isolib_internal;
   import as3isolib.display.IsoSprite;
   import flash.geom.Point;
   
   use namespace as3isolib_internal;
   
   public class IsoGameSprite extends IsoSprite
   {
      
      public function IsoGameSprite()
      {
         super();
      }
      
      // rte: one moved or culled object makes the scene render every object (about 500 on an island, on every
      // tick while the map is dragged). With no flag set and no children that call does nothing: skip it.
      override public function render(param1:Boolean = true) : void
      {
         if(numChildren == 0 && !bSpritesInvalidated && !bPositionInvalidated && !bSizeInvalidated && !bVisibilityInvalidated && !bInvalidateEventDispatched && !includeInLayoutChanged)
         {
            return;
         }
         super.render(param1);
      }
      
      public function pickObject(param1:Point) : Boolean
      {
         return false;
      }
   }
}

