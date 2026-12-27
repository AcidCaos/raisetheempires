package rendering.rendering2d
{
   import core.ZGlobal;
   import core.gameobjects.GameItem;
   import core.managers.WorldResourceManager;
   import core.resource.ResourceInfo;
   import displays.ImageLoaderFactory;
   import flash.display.Bitmap;
   import flash.display.BitmapData;
   import flash.display.DisplayObject;
   import flash.display.DisplayObjectContainer;
   import flash.display.MovieClip;
   import flash.display.Sprite;
   import flash.events.Event;
   import flash.events.MouseEvent;
   import flash.geom.Point;
   import flash.geom.Rectangle;
   import flash.text.TextField;
   import flash.text.TextFormat;
   import flash.utils.getTimer;
   import utils.ZGameUtils;
   import zlabs.Zlab;
   
   // rte: also the home of the phone layout's side panels. The battlefield is 760x640 in the middle of a wide phone;
   // the panels left and right of it are designed 213.5 wide and 411 high (img/battle holds the pictures).
   public class FullScreenBorders
   {
      
      public static const PANEL_WIDTH:Number = 213.5;
      
      public static const PANEL_HEIGHT:Number = 411;
      
      // true while a battlefield with borders is on screen
      public static var shown:Boolean = false;
      
      // true while the unit list of the battle setup stands in the left panel
      public static var unitList:Boolean = false;
      
      private static var LEFT:int = 0;
      
      private static var RIGHT:int = 1;
      
      private var m_borders:Array = null;
      
      private var m_parent:Sprite = null;
      
      private var m_width:int = 0;
      
      private var m_height:int = 0;
      
      public function FullScreenBorders(param1:Sprite, param2:int)
      {
         super();
         this.m_parent = param1;
         this.m_width = param2;
      }
      
      private static function get zoom() : Number
      {
         return Math.max(1,Zlab.mainStage.stageHeight / 640);
      }
      
      private static function get sideWidth() : Number
      {
         return (Zlab.mainStage.stageWidth - 760 * zoom) * 0.5;
      }
      
      // Is there room for the panels? Otherwise (tablets, 16:9) the game keeps its bars at the bottom.
      public static function get side() : Boolean
      {
         return sideWidth * PANEL_HEIGHT / Zlab.mainStage.stageHeight >= 160;
      }
      
      // Stage pixels per design pixel.
      public static function get unit() : Number
      {
         return Math.min(Zlab.mainStage.stageHeight / PANEL_HEIGHT,sideWidth / PANEL_WIDTH);
      }
      
      public static function panelX(param1:Boolean) : Number
      {
         var gap:Number = (sideWidth - PANEL_WIDTH * unit) * 0.5;
         return param1 ? Zlab.mainStage.stageWidth - sideWidth + gap : gap;
      }
      
      public static function get panelY() : Number
      {
         return (Zlab.mainStage.stageHeight - PANEL_HEIGHT * unit) * 0.5;
      }
      
      // A picture of img/battle; "units_l*" stands for units_l_id or units_l_en.
      public static function art(param1:DisplayObjectContainer, param2:String, param3:Number, param4:Number, param5:Number, param6:Number) : Bitmap
      {
         // both languages call themselves en_US, so look at a text
         var indonesian:Boolean = ZGameUtils.ZlocT("Dialogs","BattleSelect_FightNow").indexOf("Fight") != 0;
         return picture(param1,"/img/battle/" + param2.replace("*",indonesian ? "_id" : "_en") + ".png",param3,param4,param5,param6);
      }
      
      public static function picture(param1:DisplayObjectContainer, param2:String, param3:Number, param4:Number, param5:Number, param6:Number) : Bitmap
      {
         var bitmap:Bitmap = new Bitmap();
         bitmap.x = param3;
         bitmap.y = param4;
         param1.addChild(bitmap);
         ImageLoaderFactory.CreateImageLoader(param2,null,function(file:String, data:BitmapData):void
         {
            bitmap.bitmapData = data;
            bitmap.smoothing = true;
            bitmap.width = param5;
            bitmap.height = param6;
         });
         return bitmap;
      }
      
      public static function put(param1:DisplayObject, param2:Number, param3:Number, param4:Number) : void
      {
         if(!param1)
         {
            return;
         }
         param1.scaleX = param1.scaleY = param4;
         param1.x = param2;
         param1.y = param3;
      }
      
      public static function putText(param1:TextField, param2:Number, param3:Number, param4:Number, param5:Number, param6:String) : void
      {
         var format:TextFormat = param1.defaultTextFormat;
         put(param1,param2,param3,param5);
         param1.width = param4 / param5;
         format.align = param6;
         param1.defaultTextFormat = format;
         param1.setTextFormat(format);
      }
      
      // Like putText for a text already set: one line, made smaller when it is too long.
      public static function fitText(param1:TextField, param2:Number, param3:Number, param4:Number, param5:Number, param6:String) : void
      {
         param1.wordWrap = false;
         putText(param1,param2,param3,param4,Math.min(param5,param4 / (param1.textWidth + 6)),param6);
      }
      
      // A line of text in the font of the text field param2.
      public static function text(param1:DisplayObjectContainer, param2:TextField, param3:String, param4:Number, param5:Number, param6:Number, param7:Number, param8:uint) : TextField
      {
         var tf:TextField = new TextField();
         var format:TextFormat = param2.defaultTextFormat;
         format.size = 24;
         format.color = param8;
         format.align = "center";
         tf.embedFonts = true;
         tf.selectable = tf.mouseEnabled = false;
         tf.defaultTextFormat = format;
         tf.height = 36;
         tf.x = param4;
         tf.y = param5;
         param1.addChild(tf);
         setText(tf,param3,param6,param7);
         return tf;
      }
      
      // One line of param4 height, made smaller when it is wider than param3.
      public static function setText(param1:TextField, param2:String, param3:Number, param4:Number) : void
      {
         param1.text = param2;
         param1.scaleX = param1.scaleY = Math.min(param4 / 24,param3 / (param1.textWidth + 6));
         param1.width = param3 / param1.scaleX;
      }
      
      // Medals and resources over the places drawn in shop_r. Returns the text fields for updateWallet.
      public static function wallet(param1:DisplayObjectContainer, param2:TextField, param3:Number) : Object
      {
         var info:ResourceInfo = null;
         var y:Number = 58;
         var amounts:Object = {};
         art(param1,"shop_medal",param3 + 9,y + 1,22,22);
         amounts["cash"] = text(param1,param2,"",param3 + 32,y + 3,70,14,16777215);
         for each(info in WorldResourceManager.instance.resourceInfo)
         {
            if(info.showInWallet && y < 270)
            {
               y += 28;
               picture(param1,WorldResourceManager.instance.getResourceImageURLByType(info.type,WorldResourceManager.MEDIUM_ICON),param3 + 9,y + 1,22,22);
               amounts[info.type] = text(param1,param2,"",param3 + 32,y + 3,70,14,16777215);
            }
         }
         updateWallet(amounts);
         return amounts;
      }
      
      public static function updateWallet(param1:Object) : void
      {
         var type:String = null;
         for(type in param1)
         {
            setText(param1[type],String(type == "cash" ? ZGlobal.player.cash : ZGlobal.player.resources.resourceAmounts[type]),70,14);
         }
      }
      
      // Calls param2(-1) after a swipe to the right and param2(1) after a swipe to the left over param1.
      public static function swipe(param1:DisplayObjectContainer, param2:Function) : void
      {
         var downX:Number = NaN;
         var time:int = 0;
         param1.addEventListener(MouseEvent.MOUSE_DOWN,function(event:MouseEvent):void
         {
            downX = event.stageX;
         },true);
         param1.addEventListener(MouseEvent.MOUSE_UP,function(event:MouseEvent):void
         {
            var dx:Number = event.stageX - downX;
            downX = NaN;
            if(Math.abs(dx) >= Zlab.mainStage.stageHeight * 0.12)
            {
               time = getTimer();
               param2(dx > 0 ? -1 : 1);
            }
         },true);
         // the click that ends a swipe must not press what is under it
         param1.addEventListener(MouseEvent.CLICK,function(event:MouseEvent):void
         {
            if(time && getTimer() - time < 300)
            {
               event.stopImmediatePropagation();
            }
         },true);
      }
      
      // Is the screen wide enough for the unit windows (barracks, labs) to use all of it?
      public static function get wide() : Boolean
      {
         return Zlab.mainStage.stageWidth / Zlab.mainStage.stageHeight >= 1.95;
      }
      
      // Full-screen frame of the unit windows, in design pixels 411 high: building left, resources right, and
      // param4 in the middle (param5: a wide middle, without the resources). Everything else in the window param1 is hidden. param3 is the exit button.
      public static function unitWindow(param1:MovieClip, param2:TextField, param3:DisplayObject, param4:String, param5:Boolean = false) : Sprite
      {
         var u:Number = Zlab.mainStage.stageHeight / 411;
         var w:Number = Zlab.mainStage.stageWidth / u;
         var side:Sprite = new Sprite();
         var i:int = 0;
         while(i < param1.numChildren)
         {
            param1.getChildAt(i).visible = false;
            i++;
         }
         param1.x = param1.y = 0;
         side.scaleX = side.scaleY = u;
         param1.addChildAt(side,0);
         art(side,"shop_bg",0,0,w,411);
         art(side,"unit_l",4,4,168,403);
         art(side,param4,176,4,w - (param5 ? 180 : 296),403);
         if(!param5)
         {
            art(side,"shop_r",w - 116,4,112,403);
            param1.rteWallet = wallet(side,param2,w - 116);
         }
         param3.visible = true;
         put(param3,(w - 52) * u,9 * u,42 / 33.5 * u);
         return side;
      }
      
      // Puts the cards of a GridScreen (param4..param7 is their place inside param3) into the middle of that frame.
      public static function unitGrid(param1:MovieClip, param2:Sprite, param3:MovieClip, param4:Number, param5:Number, param6:Number, param7:Number, param8:TextField) : void
      {
         var u:Number = param2.scaleX;
         var w:Number = Zlab.mainStage.stageWidth / u;
         var s:Number = Math.min((w - 308) / param6,391 / param7);
         var grid:MovieClip = param3;
         grid.visible = true;
         put(grid,(176 + (w - 296 - param6 * s) / 2 - param4 * s) * u,(205.5 - param7 * s / 2 - param5 * s) * u,s * u);
         put(grid.arrowLt_bt,((w - 111) * u - grid.x) / grid.scaleX,(342 * u - grid.y) / grid.scaleX,48 / 37 / s);
         put(grid.arrowRt_bt,((w - 57) * u - grid.x) / grid.scaleX,(342 * u - grid.y) / grid.scaleX,48 / 37 / s);
         // GridScreen keeps these up to date and turns the pages
         grid.rteWallet = param1.rteWallet;
         grid.rtePage = text(param2,param8,"",w - 112,314,104,15,4869683);
         swipe(param1,function(step:int):void
         {
            grid.rteStep(step);
         });
      }
      
      // Name, picture and description of the building in the left panel. param6: room for the description.
      public static function unitTexts(param1:MovieClip, param2:Sprite, param3:TextField, param4:TextField, param5:String, param6:Number = 190) : void
      {
         var u:Number = param2.scaleX;
         var s:Number = 0.85;
         var info:TextField = text(param2,param4,"",14,206,148,14,4869683);
         var bitmap:Bitmap = new Bitmap();
         param1.addChild(param3);
         param3.visible = true;
         param3.wordWrap = param3.multiline = true;
         do
         {
            putText(param3,10 * u,8 * u,156 * u,s * u,"center");
            s -= 0.05;
         }
         while(s > 0.3 && param3.numLines > Math.min(2,param3.text.split(" ").length));
         param3.height = 52 / param3.scaleY * u;
         if(param3.numLines == 1)
         {
            param3.y = 18 * u;
         }
         info.wordWrap = info.multiline = true;
         info.text = param4.text;
         info.scaleX = info.scaleY = 15 / 24;
         do
         {
            info.scaleX = info.scaleY = info.scaleX - 1 / 24;
            info.width = 148 / info.scaleX;
         }
         while(info.scaleX > 0.34 && info.textHeight * info.scaleY > param6 - 4);
         info.height = param6 / info.scaleY;
         param2.addChild(bitmap);
         if(param5)
         {
            ImageLoaderFactory.CreateImageLoader(param5,null,function(file:String, data:BitmapData):void
            {
               var k:Number = Math.min(144 / data.width,128 / data.height);
               bitmap.bitmapData = data;
               bitmap.smoothing = true;
               put(bitmap,88 - data.width * k / 2,132 - data.height * k / 2,k);
            });
         }
      }
      
      // The windows with a few cards in a row (parts, crew, market, depot) in the frame of the unit windows. They are
      // told apart by their clips, so that the many classes behind them stay as they are. Called by WindowManager
      // before a window is first seen.
      public static function dress(param1:DisplayObjectContainer) : void
      {
         var clip:MovieClip = param1.numChildren > 0 ? param1.getChildAt(0) as MovieClip : null;
         var dialog:MovieClip = null;
         var cards:DisplayObject = null;
         if(!wide || !clip || param1.name == "fullScreen")
         {
            return;
         }
         if(clip.slots_mc && clip.buyAll_bt && clip.title_tf && clip.description_tf && clip.exit_bt)
         {
            cardWindow(clip,clip.slots_mc,clip.buyAll_bt,clip.instructions_tf,clip.unitCard_mc);
         }
         else if(clip.build_bt && clip.title_tf && clip.description_tf && clip.exit_bt && clip.panel_mc)
         {
            cards = slotContainer(clip);
            if(!cards)
            {
               return;
            }
            cardWindow(clip,cards,clip.build_bt,null,clip.icon);
         }
         else if(clip.selectionDialog_mc && clip.selectionDialog_mc.forSale_mc && clip.title_mc && clip.exit_bt)
         {
            marketWindow(clip);
         }
         else if(clip.GridDialog_mc && clip.GridDialog_mc.upperGrid_mc && clip.GridDialog_mc.upperGrid_mc.getMoreBtn)
         {
            dialog = clip.GridDialog_mc;
            clip.x = clip.y = 0;
            depotWindow(dialog,dialog.upperGrid_mc);
         }
         else
         {
            return;
         }
         param1.name = "fullScreen";
         param1.scaleX = param1.scaleY = 1;
         param1.x = param1.y = 0;
      }
      
      // the crew windows put their cards into a plain sprite
      private static function slotContainer(param1:MovieClip) : DisplayObject
      {
         var child:DisplayObjectContainer = null;
         var i:int = param1.numChildren;
         while(i-- > 0)
         {
            child = param1.getChildAt(i) as DisplayObjectContainer;
            if(child is Sprite && !(child is MovieClip) && child.numChildren > 0 && child.height > 40)
            {
               return child;
            }
         }
         return null;
      }
      
      private static function cardWindow(param1:MovieClip, param2:DisplayObject, param3:MovieClip, param4:TextField, param5:DisplayObject) : void
      {
         var u:Number = Zlab.mainStage.stageHeight / 411;
         var w:Number = Zlab.mainStage.stageWidth / u;
         var overlay:DisplayObject = overlayOf(param1,param3);
         var back:DisplayObject = param1.back_bt && param1.back_bt.visible ? param1.back_bt : null;
         var backOverlay:DisplayObject = back ? overlayOf(param1,back) : null;
         var picture:Boolean = param5 && param5.visible;
         var side:Sprite = unitWindow(param1,param1.description_tf,param1.exit_bt,"shop_m",true);
         var bounds:Rectangle = null;
         var medals:TextField = null;
         var amount:int = -1;
         var top:Number = 16;
         unitTexts(param1,side,param1.title_tf,param1.description_tf,null,back ? 118 : 162);
         if(picture)
         {
            place(param5,16,66,144,132);
         }
         if(param4 && param4.text)
         {
            text(side,param1.description_tf,param4.text,200,18,w - 280,17,16777215);
            top = 48;
         }
         place(param2,190,top,w - 208,334 - top);
         place(param3,176 + (w - 180) / 2 - 170,344,340,50,overlay);
         if(back)
         {
            place(back,20,330,136,36,backOverlay);
         }
         art(side,"shop_medal",56,374,22,22);
         medals = text(side,param1.description_tf,"",80,376,60,15,4869683);
         side.addEventListener(Event.ENTER_FRAME,function(event:Event):void
         {
            if(ZGlobal.player.cash != amount)
            {
               amount = ZGlobal.player.cash;
               setText(medals,String(amount),60,15);
            }
         });
      }
      
      // A ZGameButton is pressed through an unseen clip next to its picture.
      private static function overlayOf(param1:MovieClip, param2:DisplayObject) : DisplayObject
      {
         var bounds:Rectangle = param2.getBounds(param1);
         var child:MovieClip = null;
         var i:int = param1.numChildren;
         while(i-- > 0)
         {
            child = param1.getChildAt(i) as MovieClip;
            if(child && child.buttonPointer && Math.abs(child.x - bounds.x) < 3 && Math.abs(child.y - bounds.y) < 3)
            {
               return child;
            }
         }
         return null;
      }
      
      // Shows param1 as large as fits into a box (design pixels), in its middle; param6 is laid over it.
      private static function place(param1:DisplayObject, param2:Number, param3:Number, param4:Number, param5:Number, param6:DisplayObject = null) : void
      {
         var u:Number = Zlab.mainStage.stageHeight / 411;
         var bounds:Rectangle = null;
         var s:Number = 1;
         param1.visible = true;
         param1.scaleX = param1.scaleY = 1;
         bounds = param1.getBounds(param1);
         if(bounds.width < 1 || bounds.height < 1)
         {
            // a picture still to come
            bounds = new Rectangle(0,0,96,96);
         }
         s = Math.min(param4 / bounds.width,param5 / bounds.height) * u;
         put(param1,(param2 + param4 / 2) * u - (bounds.x + bounds.width / 2) * s,(param3 + param5 / 2) * u - (bounds.y + bounds.height / 2) * s,s);
         if(param6)
         {
            param6.visible = true;
            param6.scaleX = param6.scaleY = 1;
            param6.x = param1.x + bounds.x * s;
            param6.y = param1.y + bounds.y * s;
            param6.width = bounds.width * s;
            param6.height = bounds.height * s;
         }
      }
      
      private static function marketWindow(param1:MovieClip) : void
      {
         var u:Number = Zlab.mainStage.stageHeight / 411;
         var w:Number = Zlab.mainStage.stageWidth / u;
         var s:Number = Math.min((w - 312) / 692,391 / 440) * u;
         var list:MovieClip = param1.selectionDialog_mc.forSale_mc;
         var side:Sprite = unitWindow(param1,param1.subtitle_tf,param1.exit_bt,"shop_m");
         unitTexts(param1,side,param1.title_mc,param1.subtitle_tf,ZGlobal.gameSettings.getImageByName("Market","icon"));
         param1.selectionDialog_mc.visible = true;
         put(param1.selectionDialog_mc,(176 + (w - 296) / 2) * u - 383 * s,205.5 * u - 220 * s,s);
         list.getChildAt(0).visible = false;
         list.inventoryTitle_tf.visible = false;
         s /= u;
         put(list.arrowLt_bt,(w - 111 - param1.selectionDialog_mc.x / u) / s,(342 - param1.selectionDialog_mc.y / u) / s,48 / 37 / s);
         put(list.arrowRt_bt,(w - 57 - param1.selectionDialog_mc.x / u) / s,(342 - param1.selectionDialog_mc.y / u) / s,48 / 37 / s);
         // the arrows stand outside the list: in front of the cart
         param1.selectionDialog_mc.setChildIndex(list,param1.selectionDialog_mc.numChildren - 1);
      }
      
      private static function depotWindow(param1:MovieClip, param2:MovieClip) : void
      {
         var u:Number = Zlab.mainStage.stageHeight / 411;
         var mask:DisplayObject = param2.mask_mc;
         var side:Sprite = null;
         var name:String = null;
         var image:String = null;
         var item:GameItem = null;
         param1.x = param1.y = 0;
         side = unitWindow(param1,param2.description_tf,param1.exit_bt,"shop_m");
         unitGrid(param1,side,param2,mask.x,mask.y,mask.width,mask.height,param2.description_tf);
         for each(name in ["Warehouse Army 01","Warehouse Navy 01","Warehouse Air 01"])
         {
            item = ZGlobal.gameSettings.getItemByName(name,GameItem) as GameItem;
            if(item && item.getFriendlyName(GameItem.MENU_FRIENDLYNAME) == param2.title_tf.text)
            {
               image = ZGlobal.gameSettings.getImageByName(name,"icon");
            }
         }
         unitTexts(param1,side,param2.title_tf,param2.description_tf,image,116);
         param2.getChildAt(0).visible = param2.description_tf.visible = param2.instruction_tf.visible = false;
         param1.addChild(param2.getMoreBtn);
         place(param2.getMoreBtn,12,352,152,44);
         param1.addChild(param2.capacity_tf);
         putText(param2.capacity_tf,12 * u,326 * u,152 * u,u * 0.8,"center");
         param2.capacity_tf.textColor = 4869683;
         param2.rteStep(0);
      }
      
      // A menu in the middle of the screen: the lists of battles and campaigns, which folded out too small to tap.
      // param1 becomes its parent. Returns the clip for a GridScreen; call sheetCards when its cards are there.
      public static function sheet(param1:DisplayObjectContainer, param2:String, param3:TextField, param4:Function) : MovieClip
      {
         var stage:Object = Zlab.mainStage;
         var u:Number = stage.stageHeight / 411;
         var root:Sprite = new Sprite();
         var panel:Sprite = new Sprite();
         var menu:MovieClip = new MovieClip();
         var cross:Sprite = new Sprite();
         var corner:Point = param1.globalToLocal(new Point(0,0));
         root.x = corner.x;
         root.y = corner.y;
         root.scaleX = root.scaleY = u;
         root.graphics.beginFill(0,0.55);
         root.graphics.drawRect(0,0,stage.stageWidth / u,411);
         root.graphics.endFill();
         root.addEventListener(MouseEvent.CLICK,function(event:MouseEvent):void
         {
            if(event.target == root)
            {
               param4();
            }
         });
         root.addChild(panel);
         panel.x = (stage.stageWidth / u - 500) / 2;
         panel.y = 41;
         art(panel,"shop_m",0,0,500,330);
         text(panel,param3,param2,60,18,380,26,16777215);
         menu.anchor_mc = new MovieClip();
         menu.mask_mc = new MovieClip();
         menu.mask_mc.graphics.beginFill(0);
         menu.mask_mc.graphics.drawRect(0,0,500,330);
         menu.addChild(menu.anchor_mc);
         menu.addChild(menu.mask_mc);
         panel.addChild(menu);
         cross.graphics.lineStyle(3,16777215);
         cross.graphics.beginFill(11674146);
         cross.graphics.drawRoundRect(0,0,42,42,12,12);
         cross.graphics.endFill();
         cross.graphics.lineStyle(6,16777215);
         cross.graphics.moveTo(13,13);
         cross.graphics.lineTo(29,29);
         cross.graphics.moveTo(29,13);
         cross.graphics.lineTo(13,29);
         cross.x = 470;
         cross.y = -12;
         cross.buttonMode = true;
         cross.addEventListener(MouseEvent.CLICK,function(event:MouseEvent):void
         {
            param4();
         });
         panel.addChild(cross);
         menu.rteRoot = root;
         param1.addChild(root);
         return menu;
      }
      
      public static function sheetCards(param1:MovieClip) : void
      {
         var cards:DisplayObjectContainer = param1.anchor_mc;
         var count:int = cards.numChildren;
         var columns:int = count > 4 ? 2 : 1;
         var rows:int = Math.ceil(count / columns);
         var card:MovieClip = null;
         var bounds:Rectangle = null;
         var s:Number = 1;
         var i:int = 0;
         cards.x = cards.y = 0;
         while(i < count)
         {
            card = cards.getChildAt(i) as MovieClip;
            card.visible = true;
            card.scaleX = card.scaleY = 1;
            bounds = card.default_btn.getBounds(card);
            s = Math.min((460 / columns - 10) / bounds.width,Math.min(74,240 / rows - 8) / bounds.height);
            put(card,250 + (i % columns - columns / 2 + 0.5) * 460 / columns - (bounds.x + bounds.width / 2) * s,185 + (int(i / columns) - rows / 2 + 0.5) * (bounds.height * s + 8) - (bounds.y + bounds.height / 2) * s,s);
            i++;
         }
      }
      
      public static function clear(param1:DisplayObjectContainer) : void
      {
         while(param1.numChildren > 0)
         {
            param1.removeChildAt(0);
         }
      }
      
      public function dispose() : void
      {
         this.removeBorders();
         this.m_parent = null;
      }
      
      public function addBorders() : void
      {
         this.removeBorders();
         shown = true;
         this.m_borders = new Array();
         var _loc1_:Sprite = this.createBorder(LEFT);
         this.m_parent.addChild(_loc1_);
         this.m_borders.push(_loc1_);
         _loc1_ = this.createBorder(RIGHT);
         this.m_parent.addChild(_loc1_);
         this.m_borders.push(_loc1_);
      }
      
      protected function get width() : int
      {
         return this.m_width;
      }
      
      protected function createBorder(param1:uint) : Sprite
      {
         var _loc2_:Sprite = new Sprite();
         switch(param1)
         {
            case LEFT:
               _loc2_.graphics.beginFill(0);
               _loc2_.graphics.moveTo(0,0);
               _loc2_.graphics.lineTo(-1200,0);
               _loc2_.graphics.lineTo(-1200,Zlab.mainStage.stageHeight);
               _loc2_.graphics.lineTo(0,Zlab.mainStage.stageHeight);
               _loc2_.graphics.endFill();
               break;
            case RIGHT:
               _loc2_.graphics.beginFill(0);
               _loc2_.graphics.moveTo(this.m_width,0);
               _loc2_.graphics.lineTo(this.m_width + 1200,0);
               _loc2_.graphics.lineTo(this.m_width + 1200,Zlab.mainStage.stageHeight);
               _loc2_.graphics.lineTo(this.m_width,Zlab.mainStage.stageHeight);
               _loc2_.graphics.endFill();
         }
         if(side)
         {
            var w:Number = sideWidth / zoom;
            art(_loc2_,"wood",param1 == LEFT ? -w : this.m_width,0,w,Zlab.mainStage.stageHeight / zoom);
         }
         return _loc2_;
      }
      
      public function removeBorders() : void
      {
         var _loc1_:Sprite = null;
         if(null != this.m_borders)
         {
            shown = false;
            for each(_loc1_ in this.m_borders)
            {
               this.m_parent.removeChild(_loc1_);
            }
            this.m_borders = null;
         }
      }
   }
}

