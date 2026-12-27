package displays.screens
{
   import core.ZGlobal;
   import flash.display.Sprite;
   import flash.display.Stage;
   import flash.text.TextField;
   import rendering.rendering2d.FullScreenBorders;
   import zlabs.Zlab;
   import core.managers.tutorialManager.TutorialManager;
   import flash.display.DisplayObject;
   import flash.display.MovieClip;
   import flash.events.MouseEvent;
   import sound.ButtonSound;
   import utils.TextFieldUtil;
   import utils.ZGameUtils;
   
   public class CategoryDialog extends SlotDialog
   {
      
      protected var m_categoryWindow:MovieClip;
      
      protected var m_tooltip:ItemTooltip = null;
      
      protected var m_iconLoaders:Array;
      
      protected var m_categoryButtons:Array = null;
      
      protected var m_categoryIndex:int = 0;
      
      protected var m_numCategories:int = 0;
      
      // rte: full-screen layout for phones: tabs left, eight big cards, resources and page arrows right.
      private var m_sideArt:Sprite = null;
      
      private var m_selected:DisplayObject = null;
      
      private var m_page:TextField = null;
      
      private var m_amounts:Object = null;
      
      public function CategoryDialog(param1:String = "")
      {
         super(param1);
         this.contentWidth = this.m_categoryWindow.width;
         this.contentHeight = this.m_categoryWindow.height;
         m_origOffsetX = this.m_categoryWindow.x;
         m_origOffsetY = this.m_categoryWindow.y;
         addChild(this.m_categoryWindow);
      }
      
      protected function initCategoryButtons() : void
      {
         var _loc3_:XML = null;
         var _loc4_:CategoryDialogTab = null;
         var _loc1_:XMLList = this.getCategories();
         this.m_numCategories = _loc1_.length();
         this.m_categoryButtons = new Array();
         var _loc2_:int = 0;
         while(_loc2_ < this.m_numCategories)
         {
            _loc3_ = _loc1_[_loc2_];
            _loc4_ = new CategoryDialogTab(this.m_categoryWindow["tab" + _loc2_],_loc2_,_loc3_,this.onClick);
            m_buttonSounds.addButton(_loc4_.overlay,ButtonSound.DEFAULT);
            if(Boolean(m_initData) && Boolean(m_initData.disableStoreTabs) && this.getTabIndexFromLabel(m_initData.tab) != _loc2_)
            {
               _loc4_.enabled = false;
            }
            if(_loc3_.@label == "New")
            {
               _loc4_.showNewText(true);
            }
            this.m_categoryButtons.push(_loc4_);
            _loc2_++;
         }
      }
      
      protected function selectCategoryButton(param1:int) : void
      {
         var _loc2_:int = 0;
         while(_loc2_ < this.m_numCategories)
         {
            this.m_categoryButtons[_loc2_].selected = false;
            this.dispatchCategoryHighlightEvent(_loc2_);
            _loc2_++;
         }
         if(param1 < this.m_numCategories)
         {
            this.m_categoryButtons[param1].selected = true;
            TextFieldUtil.processTextField(this.m_categoryWindow.selected_tf,ZGameUtils.ZlocT("Dialogs",this.m_categoryButtons[param1].xml.@displayKey));
            this.showCategory(param1);
         }
         this.updateSide();
      }
      
      protected function showCategory(param1:int) : void
      {
         this.removeTiles();
         this.m_categoryIndex = param1;
         m_tileSet = 0;
         m_data = new Array();
         var _loc2_:XML = this.m_categoryButtons[param1].xml;
         this.addItemsToCategories(param1,_loc2_);
         addAllComponents(0);
         if(Boolean(m_initData) && m_initData.hasOwnProperty("focusGameItemCode"))
         {
            gotoTileSetFromGameItemCode(m_initData.focusGameItemCode);
         }
         else
         {
            setCurrentTileSet(m_tileSet);
         }
      }
      
      override protected function removeTiles() : void
      {
         if(null != this.m_tooltip)
         {
            this.m_tooltip.parent.removeChild(this.m_tooltip);
            this.m_tooltip.destroy();
            this.m_tooltip = null;
         }
         super.removeTiles();
      }
      
      override public function onShow() : void
      {
         this.m_iconLoaders = new Array();
         this.m_categoryWindow.exit_bt.addEventListener(MouseEvent.MOUSE_UP,this.onCloseClick,false,0,true);
         initDialog();
         // The first tutorial steps lock the tabs; tablets and narrow screens have no room for the side panels.
         if(!(m_initData && m_initData.disableStoreTabs) && Zlab.mainStage.stageWidth / Zlab.mainStage.stageHeight >= 1.7)
         {
            this.layoutSide();
         }
         if(Boolean(m_initData) && Boolean(m_initData.tab))
         {
            this.selectCategoryButton(this.getTabIndexFromLabel(m_initData.tab));
         }
         else
         {
            this.selectCategoryButton(this.getStoredTab());
         }
         if(Boolean(m_initData) && Boolean(m_initData.disableStoreTabs))
         {
            ZGameUtils.disableButton(this.m_categoryWindow.exit_bt,this.onCloseClick);
         }
      }
      
      protected function getTabIndexFromLabel(param1:String) : Number
      {
         var _loc4_:XML = null;
         var _loc2_:XMLList = this.getCategories();
         var _loc3_:Number = 0;
         for each(_loc4_ in _loc2_)
         {
            if(_loc4_.@label == param1)
            {
               return _loc3_;
            }
            _loc3_++;
         }
         return this.getStoredTab();
      }
      
      protected function getCategories() : XMLList
      {
         return null;
      }
      
      protected function dispatchCategoryHighlightEvent(param1:int) : void
      {
      }
      
      protected function dispatchCategoryClickEvent(param1:int) : void
      {
      }
      
      protected function addItemsToCategories(param1:int, param2:XML) : void
      {
         this.addItems(param2);
      }
      
      protected function addItems(param1:XML) : void
      {
      }
      
      protected function getStoredTab() : int
      {
         return 0;
      }
      
      protected function setStoredTab(param1:int) : void
      {
         this.dispatchCategoryClickEvent(param1);
      }
      
      protected function onCloseClick(param1:MouseEvent) : void
      {
         var _loc2_:CategoryDialogTab = null;
         this.removeTiles();
         this.m_categoryWindow.exit_bt.removeEventListener(MouseEvent.CLICK,this.onCloseClick);
         for each(_loc2_ in this.m_categoryButtons)
         {
            _loc2_.destroy();
         }
         this.m_categoryButtons = null;
         if(param1)
         {
            param1.stopPropagation();
         }
         close();
      }
      
      protected function onClick(param1:MouseEvent) : void
      {
         var _loc2_:int = 0;
         if(param1 != null)
         {
            _loc2_ = this.indexOfTabContaining(param1.target as DisplayObject);
            if(_loc2_ != this.m_categoryIndex)
            {
               this.setStoredTab(_loc2_);
               this.selectCategoryButton(_loc2_);
            }
         }
         if(Boolean(m_initData) && Boolean(m_initData.motd))
         {
            TutorialManager.instance.removeArrows();
         }
      }
      
      protected function indexOfTabContaining(param1:DisplayObject) : int
      {
         var _loc2_:int = 0;
         while(_loc2_ < this.m_categoryButtons.length)
         {
            if(this.m_categoryButtons[_loc2_].clip.contains(param1))
            {
               return _loc2_;
            }
            _loc2_++;
         }
         return -1;
      }
      
      override public function centerWithinStage(param1:Stage) : void
      {
         if(this.m_sideArt)
         {
            this.layoutSide();
         }
         else
         {
            super.centerWithinStage(param1);
         }
      }
      
      // Design pixels: the screen is 411 high and w wide.
      private function layoutSide() : void
      {
         var u:Number = Zlab.mainStage.stageHeight / 411;
         var w:Number = Zlab.mainStage.stageWidth / u;
         var r:Number = w - 116;
         var i:int = 0;
         var tab:MovieClip = null;
         var tabX:Number = 0;
         var tabY:Number = 0;
         var first:Boolean = this.m_sideArt == null;
         this.x = this.y = 0;
         m_categoryWindow.x = m_categoryWindow.y = 0;
         m_window.x = m_window.y = 0;
         if(first)
         {
            i = 0;
            while(i < m_categoryWindow.numChildren)
            {
               m_categoryWindow.getChildAt(i).visible = false;
               i++;
            }
            // the black places behind the inventory cards
            i = 0;
            while(i < m_window.numChildren)
            {
               if(m_window.getChildAt(i).name.indexOf("instance") == 0)
               {
                  m_window.getChildAt(i).visible = false;
               }
               i++;
            }
            m_window.visible = m_categoryWindow.exit_bt.visible = m_categoryWindow.title_mc.visible = true;
            // tells WindowManager that this window fits itself
            this.name = "fullScreen";
            this.m_sideArt = new Sprite();
            m_categoryWindow.addChildAt(this.m_sideArt,0);
            FullScreenBorders.swipe(this,this.onSwipe);
         }
         FullScreenBorders.clear(this.m_sideArt);
         this.m_sideArt.scaleX = this.m_sideArt.scaleY = u;
         FullScreenBorders.art(this.m_sideArt,"shop_bg",0,0,w,411);
         FullScreenBorders.art(this.m_sideArt,"shop_l",4,4,168,403);
         FullScreenBorders.art(this.m_sideArt,"shop_m",176,4,w - 296,403);
         FullScreenBorders.art(this.m_sideArt,"shop_r",r,4,112,403);
         this.m_selected = FullScreenBorders.art(this.m_sideArt,"shop_sel",8,48,80,70);
         FullScreenBorders.putText(m_categoryWindow.title_mc,10 * u,9 * u,156 * u,0.8 * u,"center");
         i = 0;
         while(i < m_numCategories && i < 10)
         {
            tab = m_categoryWindow["tab" + i];
            tabX = 10 + 80 * (i % 2);
            tabY = 50 + 70 * int(i / 2);
            // the tab itself lies unseen over its tile and takes the taps
            tab.visible = true;
            tab.alpha = 0;
            tab.mouseEnabled = false;
            tab.tooltip_mc.visible = tab.selected_tf.visible = false;
            if(tab.new_mc)
            {
               tab.new_mc.visible = false;
            }
            tab.selected_tf.mouseEnabled = false;
            tab.scaleX = 76 * u / 66;
            tab.scaleY = 66 * u / 52;
            tab.x = tabX * u + 5 * tab.scaleX;
            tab.y = tabY * u - 6 * tab.scaleY;
            if(m_categoryButtons[i].xml.@icon != undefined)
            {
               this.sidePicture(ZGlobal.getAssetURL(m_categoryButtons[i].xml.@icon),tabX + 16,tabY + 3,44);
            }
            else
            {
               FullScreenBorders.art(this.m_sideArt,"shop_star",tabX + 16,tabY + 3,44,44);
            }
            this.sideText(ZGameUtils.ZlocT("Dialogs",m_categoryButtons[i].xml.@displayKey),tabX + 1,tabY + 47,74,12,4869683);
            i++;
         }
         this.m_amounts = FullScreenBorders.wallet(this.m_sideArt,m_window.card_mc_0.itemCard_mc.itemName_tf,r);
         this.m_page = this.sideText("",r + 4,314,104,15,4869683);
         FullScreenBorders.put(m_categoryWindow.exit_bt,(r + 64) * u,9 * u,42 / 33.5 * u);
         FullScreenBorders.put(m_window.arrowLt_bt,(r + 5) * u,342 * u,48 / 37 * u);
         FullScreenBorders.put(m_window.arrowRt_bt,(r + 59) * u,342 * u,48 / 37 * u);
         var s:Number = Math.min(375 / 398,(w - 340) / 608);
         var gapX:Number = (w - 312 - 608 * s) / 3;
         gapX = Math.min(gapX,10);
         var left:Number = 176 + (w - 296 - 608 * s - 3 * gapX) / 2;
         var top:Number = 205.5 - 199 * s - 4;
         i = 0;
         while(i < getNumSlots())
         {
            FullScreenBorders.put(m_window["card_mc_" + i],(left + (i % 4) * (152 * s + gapX)) * u,(top + int(i / 4) * (199 * s + 8)) * u,s * u);
            i++;
         }
         this.updateSide();
      }
      
      private function sidePicture(param1:String, param2:Number, param3:Number, param4:Number) : void
      {
         FullScreenBorders.picture(this.m_sideArt,param1,param2,param3,param4,param4);
      }
      
      private function sideText(param1:String, param2:Number, param3:Number, param4:Number, param5:Number, param6:uint) : TextField
      {
         return FullScreenBorders.text(this.m_sideArt,m_window.card_mc_0.itemCard_mc.itemName_tf,param1,param2,param3,param4,param5,param6);
      }
      
      private function updateSide() : void
      {
         var i:int = 0;
         var pages:int = 0;
         if(!this.m_sideArt)
         {
            return;
         }
         i = m_categoryIndex;
         this.m_selected.x = 8 + 80 * (i % 2);
         this.m_selected.y = 48 + 70 * int(i / 2);
         FullScreenBorders.updateWallet(this.m_amounts);
         pages = m_data ? Math.ceil(m_data.length / getNumSlots()) : 0;
         FullScreenBorders.setText(this.m_page,pages > 0 ? m_tileSet + 1 + " / " + pages : "...",104,15);
      }
      
      override protected function fixArrows() : void
      {
         super.fixArrows();
         this.updateSide();
      }
      
      private function onSwipe(param1:int) : void
      {
         if(!m_data || !this.canSwipe())
         {
            return;
         }
         if(param1 < 0 && m_tileSet > 0)
         {
            this.onLtArrowClick(null);
         }
         else if(param1 > 0 && (m_tileSet + 1) * getNumSlots() < m_data.length)
         {
            this.onRtArrowClick(null);
         }
      }
      
      protected function canSwipe() : Boolean
      {
         return true;
      }
   }
}
